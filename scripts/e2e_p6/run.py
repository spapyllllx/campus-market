#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""
P6 浏览器 E2E 驱动（真实浏览器操作，agent-browser）。

由 scripts/e2e_p6/run_e2e.sh 调用；**整个流程必须在同一次 bash 调用内跑完**，
因为浏览器上下文不跨 Bash 调用存活（见 docs/环境与工具约定.md §6 坑 ④）。
本脚本本身也是一次进程调用，内部通过 subprocess 驱动 agent-browser 的多个子命令，
daemon 始终存活在同一次 bash 调用里。

已处理的坑（约定 §6）：
  ① 子进程 stdout 一律重定向到**文件**，绝不接管道（daemon 继承管道写端会导致父进程永久阻塞）；
  ② 不依赖 `click @ref`（对 Vue/SPA 可能返回成功却不触发事件），改用 eval + 原生 el.click()；
     给 Element Plus 输入框填值用原生 setter + dispatchEvent('input')；
  ③ JS 里的中文一律写 \uXXXX 转义，绕开 stdin 编码问题；
  ④ 收尾用 `agent-browser close --all`，不盲杀 chrome.exe；
  ⑤ eval 的输出会多包一层引号，需要循环解包；
  ⑥ 全局选项必须是**两个** argv 元素（"--session", name）。写成单个字符串
     "--session p6e2e" 时 CLI 把它当子命令，报 `Unknown command: --session p6e2e`，
     症状是 eval 全空、截图全 0 字节；
  ⑦ ElMessage 默认 3s 自动关闭，读取提示要先于关闭。

【为什么这个脚本比"能跑通"要求更高（P6 实测教训）】
第一版跑出 28 通过 / 15 失败，看着像产品缺陷，实际是**装置缺陷**：
  - 同一条命令被重复执行（首次在沙箱内被拦、随后提权重跑），第一次跑到第⑥步被中断，
    把商品状态与收藏数据改脏，并留下一个半死的浏览器会话；
  - 第二次运行时，第①步就断言"收藏数 0"，自然失败；
  - 第⑥步之后 daemon 掉线，`about:blank` 与 `Failed to connect` 被**当成产品断言失败**记了下来。

因此本版强制三条纪律，缺一不可：
  A. **隔离**：每次运行用**唯一会话名**，并用锁文件拒绝并发运行；
  B. **可复现**：开跑前校验并**重置**测试夹具（只碰本脚本自己造的那 5 件商品），
     让运行幂等 —— 重复执行得到同样结果，而不是"第二次必挂"；
  C. **自证**：区分「产品不合格」与「装置坏了」。CLI 报错（daemon 掉线、会话丢失）
     一律升级为 HarnessError 并**立即中止**，绝不计入产品失败 ——
     否则"浏览器崩了"会被读成"功能没实现"，这是最危险的假证据。

截图落 scripts/e2e_p6/，断言结果落 scripts/e2e_p6/assertions.json。

退出码：0 = 全绿；1 = 有产品断言失败；3 = 装置（Harness）错误。
"""
import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
NODE = r"C:\Users\spapy\.workbuddy\binaries\node\versions\22.22.2-3\node.exe"
AB_JS = r"C:\Users\spapy\.workbuddy\binaries\node\workspace\node_modules\agent-browser\bin\agent-browser.js"
API = "http://localhost:8081/api"
FE = "http://localhost:5173"

# 坑 ⑥：必须两个 argv 元素。会话名带时间戳，避免与上一次运行的残留 daemon 撞车。
SESSION_NAME = "p6e2e-" + time.strftime("%H%M%S")
SESSION = ["--session", SESSION_NAME]

LOCK = os.path.join(HERE, ".run.lock")
LOCK_STALE_SECONDS = 480

# 每次运行各留一份日志。
# 【为什么需要】同一条命令可能被执行两次（沙箱内尝试 + 提权重跑），两次共用同一个
# shell 重定向文件，后者的输出会把前者**覆盖掉** —— P6 实测就因此丢了一份已经跑到第⑥步的证据。
# 日志名带会话名（含时分秒），两次尝试各自留痕，不再互相覆盖。
RUNLOG = os.path.join(HERE, f"run_{SESSION_NAME}.log")

results = []
harness_errors = []


class _Tee:
    """把自己的运行日志同时写到终端与 RUNLOG，避免外层重定向互相覆盖。"""

    def __init__(self, *streams):
        self.streams = streams

    def write(self, text):
        for stream in self.streams:
            try:
                stream.write(text)
            except (OSError, ValueError):
                pass

    def flush(self):
        for stream in self.streams:
            try:
                stream.flush()
            except (OSError, ValueError):
                pass


def start_runlog():
    handle = open(RUNLOG, "w", encoding="utf-8", errors="replace")
    sys.stdout = _Tee(sys.__stdout__, handle)
    sys.stderr = _Tee(sys.__stderr__, handle)


def finish_runlog():
    try:
        sys.stdout.flush()
    except (OSError, ValueError):
        pass


# ------------------------------------------------------------------ 基础设施

class HarnessError(Exception):
    """装置层故障（浏览器/CLI/数据的准备工作没做好）。**不是**产品缺陷。"""


def record(ok, label, detail=""):
    results.append({"ok": bool(ok), "label": label, "detail": str(detail)[:400]})
    print(("[PASS] " if ok else "[FAIL] ") + label + ("" if ok else f"  —— {detail}"))


def cli_error(text):
    """CLI 自身报错的判据。返回错误摘要；正常输出返回 None。"""
    t = (text or "").strip()
    if not t:
        return "CLI 无输出"
    for marker in ("✗", "Unknown command", "Failed to connect", "Evaluation error"):
        if marker in t:
            return t[:300]
    return None


def ab(*args, out_file=None, stdin_text=None, timeout=90):
    """调 agent-browser。stdout **必须**落文件（坑 ①），编码显式 UTF-8。返回输出文本。"""
    cmd = [NODE, AB_JS] + SESSION + list(args)
    handle = open(out_file, "w", encoding="utf-8", errors="replace") if out_file else None
    try:
        proc = subprocess.run(cmd, input=stdin_text, stdout=handle or subprocess.DEVNULL,
                              stderr=subprocess.STDOUT, text=True, encoding="utf-8",
                              errors="replace", timeout=timeout)
        if handle is None:
            return ""
        handle.flush()
    except subprocess.TimeoutExpired:
        return f"✗ CLI 超时（{timeout}s）：{' '.join(args[:2])}"
    finally:
        if handle:
            handle.close()
    try:
        with open(out_file, "r", encoding="utf-8", errors="replace") as f:
            return f.read()
    except OSError:
        return ""


def js_str(value):
    """把 Python 字符串转成 **纯 ASCII** 的 JS 字面量（坑 ③：stdin 中文会因编码错乱匹配不到）。"""
    out = []
    for ch in value:
        code = ord(ch)
        if code < 128:
            out.append("\\" + ch if ch in '"\\' else ch)
        else:
            out.append("\\u%04x" % code)
    return '"' + "".join(out) + '"'


def unwrap(path, raw_text):
    """eval 的输出会多包一层引号（坑 ⑤）：循环解包直到拿到 dict/list。"""
    text = (raw_text or "").strip()
    for _ in range(4):
        try:
            value = json.loads(text)
        except json.JSONDecodeError:
            return {"_raw": text}
        if isinstance(value, str):
            text = value
            continue
        return value
    return {"_raw": text}


def guard(view, label):
    """把 CLI 层故障升级为 HarnessError（纪律 C）。"""
    if isinstance(view, dict) and "_cli_error" in view:
        raise HarnessError(f"{label}：{view['_cli_error']}")


def js(code, name, timeout=90, retries=2):
    """执行一段 JS，返回解析后的对象；CLI 故障时重试一次，仍失败则返回 _cli_error。"""
    out = os.path.join(HERE, f"_eval_{name}.json")
    last = ""
    for attempt in range(retries):
        last = ab("eval", "--stdin", out_file=out, stdin_text=code, timeout=timeout)
        err = cli_error(last)
        if err is None:
            return unwrap(out, last)
        if attempt + 1 < retries:
            time.sleep(2)  # daemon 可能正在重启
    return {"_cli_error": last.strip()[:300]}


def shot(name, label):
    path = os.path.join(HERE, name)
    text = ab("screenshot", "--full", path, out_file=os.path.join(HERE, f"_shot_{name}.log"))
    err = cli_error(text)
    if err:
        raise HarnessError(f"截图 {name} 失败：{err}")
    if not os.path.exists(path):
        raise HarnessError(f"截图 {name} 未生成")
    size = os.path.getsize(path)
    # 空白页（about:blank）截图约 3KB，正常页面 20KB+；用体积兜底识别"截了一张空图"
    record(size > 8000, f"截图 {name}（{label}）", f"size={size}")
    if size <= 8000:
        raise HarnessError(f"截图 {name} 仅 {size} 字节，疑似空白页 —— 浏览器可能已掉线")


def page_ready(timeout=60):
    """页面是否"真的到了某个真实地址"（而不是空白页 / 应用没挂载）。"""
    v = js("JSON.stringify({href: location.href,"
           " mounted: !!(document.querySelector('#app') && document.querySelector('#app').children.length)})",
           "_probe_ready", timeout=timeout, retries=2)
    if isinstance(v, dict) and v.get("_cli_error"):
        return False, v["_cli_error"]
    href = str(v.get("href") or "")
    if not v.get("mounted") or href in ("", "about:blank"):
        return False, f"href={href!r} mounted={v.get('mounted')}"
    return True, href


def open_url(url, wait=6, tries=3):
    """
    打开页面，并**复验页面真的就绪**。

    【坑 ⑩（P6 实测）：open 返回成功，不代表页面在目标地址上】
    实测第⑧步：`open` 打印了正确的页面标题与 URL（说明确实加载过），
    但紧接着的 eval 读到 `location.href === 'about:blank'` —— daemon 在两条命令之间重启了。
    此时 `screenshot` 也不报错，只是截到一张 3367 字节的空白页，
    于是"浏览器掉线"会被读成"文案不对"。所以导航之后必须复验（真地址 + #app 已挂载）。
    """
    last = ""
    for attempt in range(tries):
        last = ab("open", url, out_file=os.path.join(HERE, "_open.log"), timeout=90)
        err = cli_error(last)
        if err is None and "about:blank" not in last:
            time.sleep(wait)
            ok, info = page_ready()
            if ok:
                return
            last = f"页面未就绪（{info}）"
        time.sleep(3)
    raise HarnessError(f"打开 {url} 连续 {tries} 次失败：{str(last).strip()[:200]}")


def read_page(code, name, expect_url, recover=True, timeout=90):
    """
    读页面内容，并复验页面在真实地址上（见 open_url 的坑 ⑩）。

    recover=True：发现掉到 about:blank 就按 expect_url 重新导航后重读一次
    —— 这类掉线是环境抖动（daemon 重启），重导航即可恢复；
    recover=False：用于断言依赖"一次性提示/时序"的步骤（如未登录点收藏后的 toast），
    这类步骤无法靠重新导航复现，掉线必须**立刻**升格为装置错误，
    而不是任由断言读到空字符串、把"浏览器掉线"记成"文案不对"。
    """
    for attempt in range(2):
        v = js(code, name, timeout=timeout)
        guard(v, name)
        href = str(v.get("url") or "")
        if href and href != "about:blank":
            return v
        if attempt == 0 and recover:
            print(f"[warn] {name}：页面掉到 about:blank，按 {expect_url} 重新导航后重读")
            open_url(expect_url, wait=5, tries=2)
            continue
        break
    raise HarnessError(f"{name}：页面为空白（about:blank），"
                       + ("重新导航后仍未恢复" if recover else "本步无法靠重导航复现")
                       + "，无法据此判断产品行为")


# ------------------------------------------------------------------ 后端 / 数据库

def api_login(username, password):
    body = json.dumps({"username": username, "password": password}).encode()
    req = urllib.request.Request(API + "/auth/login", data=body, method="POST")
    req.add_header("Content-Type", "application/json")
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(req, timeout=15) as resp:
        return json.loads(resp.read().decode())["data"]["token"]


def api_post(path, token):
    req = urllib.request.Request(API + path, data=b"", method="POST")
    req.add_header("Authorization", "Bearer " + token)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=15) as resp:
            return resp.status, json.loads(resp.read().decode() or "{}")
    except urllib.error.HTTPError as e:
        return e.code, {}


def sql(statement, quiet=True):
    r = subprocess.run(["docker", "exec", "campus-market-mysql", "mysql",
                        "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}",
                        "campus_market", "-N", "-B", "-e", statement],
                       capture_output=True, text=True)
    if r.returncode != 0 and not quiet:
        print("[SQL FAIL]", (r.stderr or "").strip()[:300])
    return r.returncode == 0, (r.stdout or "").strip()


# ------------------------------------------------------------------ JS 片段

JS_DETAIL = r"""
JSON.stringify({
  url: location.href,
  title: (document.querySelector('.title') || {}).innerText || '',
  tags: (document.querySelector('.tag-row') || {}).innerText || '',
  actions: (document.querySelector('.actions') || {}).innerText || '',
  favCount: (document.querySelector('.fav-count') || {}).innerText || '',
  buttons: Array.from(document.querySelectorAll('.actions button')).map(b => b.innerText.trim()),
  descLabels: Array.from(document.querySelectorAll('.desc-table .el-descriptions__label')).map(e => e.innerText),
  favCountInTable: (Array.from(document.querySelectorAll('.desc-table tr'))
      .map(tr => tr.innerText).find(t => t.indexOf('\u6536\u85cf\u4eba\u6570') >= 0) || ''),
  emptyDesc: (document.querySelector('.el-empty__description') || {}).innerText || '',
  emptyButtons: Array.from(document.querySelectorAll('.state-card button')).map(b => b.innerText.trim()),
  stageNaturalWidth: (document.querySelector('.stage-img') || {}).naturalWidth || 0,
  navItems: Array.from(document.querySelectorAll('.nav-menu .el-menu-item')).map(e => e.innerText.trim())
})
"""

# 按文本点按钮（点 Element Plus 输入框旁的普通按钮，原生 click 最稳）
JS_CLICK_BUTTON = r"""
(() => {
  const wanted = %s;
  const btn = Array.from(document.querySelectorAll('button'))
    .find(b => b.innerText.trim() === wanted);
  if (!btn) return JSON.stringify({clicked: false});
  btn.click();
  return JSON.stringify({clicked: true});
})()
"""

JS_FAVORITES = r"""
JSON.stringify({
  url: location.href,
  cards: document.querySelectorAll('.fav-item').length,
  cardTitles: Array.from(document.querySelectorAll('.fav-item .title')).map(e => e.innerText.trim()),
  statusTags: Array.from(document.querySelectorAll('.fav-item .item-foot .el-tag')).map(e => e.innerText.trim()),
  masks: Array.from(document.querySelectorAll('.fav-item .mask')).map(e => e.innerText.trim()),
  emptyDesc: (document.querySelector('.el-empty__description') || {}).innerText || '',
  totalText: (document.querySelector('.head-sub') || {}).innerText || '',
  pagerText: (document.querySelector('.pager-row') || {}).innerText || '',
  navItems: Array.from(document.querySelectorAll('.nav-menu .el-menu-item')).map(e => e.innerText.trim())
})
"""

JS_LOGIN = r"""
(() => {
  const set = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
  const inputs = document.querySelectorAll('.auth-card input');
  if (inputs.length < 2) return JSON.stringify({ok: false, reason: 'no inputs'});
  set.call(inputs[0], %s); inputs[0].dispatchEvent(new Event('input', {bubbles: true}));
  set.call(inputs[1], %s); inputs[1].dispatchEvent(new Event('input', {bubbles: true}));
  const btn = document.querySelector('.submit-btn');
  if (!btn) return JSON.stringify({ok: false, reason: 'no submit'});
  btn.click();
  return JSON.stringify({ok: true});
})()
"""

JS_CONFIRM = r"""
(() => {
  const btns = Array.from(document.querySelectorAll('.el-message-box__btns button'));
  const primary = btns.find(b => b.className.indexOf('el-button--primary') >= 0) || btns[0];
  if (!primary) return JSON.stringify({clicked: false});
  primary.click();
  return JSON.stringify({clicked: true, text: primary.innerText.trim()});
})()
"""

JS_GUEST_DETAIL = r"""
JSON.stringify({
  url: location.href,
  msgBox: (document.querySelector('.el-message') || {}).innerText || '',
  hasToken: !!localStorage.getItem('campus_market_token')
})
"""


# ------------------------------------------------------------------ 运行前检查

def pid_alive(pid):
    """
    持锁进程是否还活着。

    【为什么必须查这个（P6 实测踩坑）】
    同一条 E2E 命令在本机会被执行两次：第一次在沙箱内被拦并终止，随后以提权方式重跑。
    第一次虽然被杀了，但它写下的锁文件还在 —— 如果只按"锁文件新不新"判断，
    提权重跑的那次会被一把**死锁**挡住，表现为"每次跑都提示另一个 E2E 正在运行"。
    查进程存活才能区分「真的并发」与「上次被杀的残留」，让运行保持可重试。

    【坑 ⑧（P6 实测）：tasklist 的输出不是 UTF-8】
    中文 Windows 的 tasklist 按本地代码页（GBK/936）输出，用 text=True + utf-8 解码会抛
    UnicodeDecodeError（实测为 `0xd0` 非法续字节），异常发生在 subprocess 的读取线程里，
    表现为"运行日志顶部冒出一段线程栈"，并且 stdout 拿不到内容。
    因此这里**不解码**，直接在 bytes 上找 PID —— 与编码完全无关。
    """
    try:
        r = subprocess.run(["tasklist", "/FI", f"PID eq {int(pid)}", "/NH"],
                           capture_output=True, timeout=15)
        return str(int(pid)).encode("ascii") in (r.stdout or b"")
    except (OSError, ValueError, subprocess.SubprocessError):
        # 查不出来时保守处理：当作存活，宁可让用户手动确认，也不要两个浏览器会话对撞
        return True


def acquire_lock():
    """拒绝并发运行：两个进程抢同一个浏览器会话会互相把对方搞崩（P6 实测）。"""
    if os.path.exists(LOCK):
        age = time.time() - os.path.getmtime(LOCK)
        try:
            holder = int(open(LOCK, encoding="utf-8").read().strip() or 0)
        except (OSError, ValueError):
            holder = 0
        if holder == 0:
            pass  # 上次运行已正常释放（内容是空的），无需提示
        else:
            alive = pid_alive(holder)
            if alive and age < LOCK_STALE_SECONDS:
                raise HarnessError(
                    f"已存在运行中的 E2E（锁文件 {LOCK}，{int(age)}s 前由 pid {holder} 建立，"
                    "该进程仍在运行）。并发运行会互相破坏浏览器会话；请等它结束后重试。")
            why = "持锁进程已结束" if not alive else f"锁已过期（{int(age)}s）"
            print(f"[warn] 发现残留锁（pid {holder}）：{why}，接管本次运行")
    with open(LOCK, "w", encoding="utf-8") as f:
        f.write(str(os.getpid()))


def release_lock():
    """
    释放锁：**只把内容清空，绝不删除文件**。

    【坑 ⑨（P6 实测，双重执行的真正根因）】
    收尾时调用 os.remove(LOCK)，被沙箱的删除安全策略拦下
    （日志 `SAFE_DELETE_BULK_CONFIRM_REQUIRED ... targets=[...\\.run.lock]`），
    整条命令因此被判失败并**以提权方式重跑一遍** —— 于是 E2E 被执行了两次：
    第一次的残留数据污染了第二次，还留下一个半死的浏览器会话。
    这正是第一版"28 通过 / 15 失败"里那 15 条假失败的真凶（不是产品缺陷）。

    写空内容同样表达"已释放"（acquire_lock 把空内容视为无锁），却不触发任何删除策略。
    结论：**验收脚本的收尾动作里不能出现删除文件**。
    """
    try:
        with open(LOCK, "w", encoding="utf-8") as f:
            f.write("")
    except OSError:
        pass


def check_browser():
    """健康探针：CLI 通了、daemon 能起、eval 能返回，才算装置可用。"""
    text = ab("session", "list", out_file=os.path.join(HERE, "_probe_session.log"))
    if cli_error(text):
        raise HarnessError(f"agent-browser CLI 不可用：{text.strip()[:200]}")
    v = js("JSON.stringify({n: 1 + 1})", "00_probe_blank", retries=3)
    guard(v, "浏览器健康探针")
    if v.get("n") != 2:
        raise HarnessError(f"浏览器健康探针返回异常：{v}")
    print("[ok] 浏览器装置健康（session=%s）" % SESSION_NAME)


def check_and_reset_fixture(args):
    """
    校验并**重置**测试夹具（纪律 B：运行幂等）。

    只碰本脚本自己造的那 5 件商品与它们的收藏行，不触碰任何其他数据。
    为什么必须重置而不是"发现脏了就直接失败"：同一条命令可能被执行两次
    （沙箱拦截后提权重跑），第二次面对的是第一次的残留 —— 直接失败会得到
    "第二次必挂"的假象，而重置后两次结果一致。
    """
    ids = [args.on_sale, args.to_sold, args.to_off, args.pending, args.deleted]
    id_list = ",".join(str(i) for i in ids)
    ok, out = sql(f"SELECT id, status, favorite_count, deleted FROM product WHERE id IN ({id_list}) ORDER BY id;")
    if not ok or not out:
        raise HarnessError(f"读不到测试夹具（商品 {id_list}）—— seed 脚本跑过了吗？")

    actual = {}
    for line in out.splitlines():
        cols = line.split("\t")
        if len(cols) >= 4:
            actual[int(cols[0])] = (cols[1], int(cols[2]), int(cols[3]))
    missing = [i for i in ids if i not in actual]
    if missing:
        raise HarnessError(f"测试夹具缺失：商品 {missing} 不存在（可能被删了）")

    want = {args.on_sale: ("ON_SALE", 0), args.to_sold: ("ON_SALE", 0),
            args.to_off: ("ON_SALE", 0), args.pending: ("PENDING_REVIEW", 0)}
    dirty = []
    for pid, (status, fav) in want.items():
        got = actual[pid]
        if got[0] != status or got[2] != 0 or got[1] != 0:
            dirty.append(f"{pid}:{got[0]}/fav={got[1]}/deleted={got[2]} 期望 {status}/fav=0/deleted=0")
    if actual[args.deleted][2] != 1 or actual[args.deleted][1] != 0:
        dirty.append(f"{args.deleted}:deleted={actual[args.deleted][2]} 期望 1")

    if dirty:
        print("[warn] 夹具不干净，重置后再跑（这通常意味着上一次运行被中断）：")
        for d in dirty:
            print("       -", d)
        sql(f"DELETE FROM favorite WHERE product_id IN ({id_list});")
        sql(f"UPDATE product SET status='ON_SALE', favorite_count=0, view_count=0, deleted=0 "
            f"WHERE id IN ({args.on_sale},{args.to_sold},{args.to_off});")
        sql(f"UPDATE product SET status='PENDING_REVIEW', favorite_count=0, view_count=0, deleted=0 "
            f"WHERE id={args.pending};")
        sql(f"UPDATE product SET status='OFF_SHELF', favorite_count=0, deleted=1 WHERE id={args.deleted};")

        ok, out = sql(f"SELECT id, status, favorite_count, deleted FROM product WHERE id IN ({id_list}) ORDER BY id;")
        again = {}
        for line in (out or "").splitlines():
            cols = line.split("\t")
            if len(cols) >= 4:
                again[int(cols[0])] = (cols[1], int(cols[2]), int(cols[3]))
        bad = [f"{pid}:{again.get(pid)}" for pid, (s, f) in want.items()
               if again.get(pid) != (s, f, 0)]
        if bad:
            raise HarnessError(f"夹具重置后仍不符合预期：{bad}")
        print("[ok] 夹具已重置为初始态（3 件在售/0 收藏、1 件待审核、1 件已删除）")
    else:
        print("[ok] 夹具初始态校验通过（3 件在售/0 收藏、1 件待审核、1 件已删除）")


# ------------------------------------------------------------------ 主流程

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--on-sale", type=int, required=True)
    ap.add_argument("--to-sold", type=int, required=True)
    ap.add_argument("--to-off", type=int, required=True)
    ap.add_argument("--pending", type=int, required=True)
    ap.add_argument("--deleted", type=int, required=True)
    ap.add_argument("--buyer", required=True)
    ap.add_argument("--password", required=True)
    args = ap.parse_args()

    start_runlog()
    print(f"[e2e] pid={os.getpid()} session={SESSION_NAME} log={os.path.basename(RUNLOG)}")
    print(f"[e2e] 目标：{FE}  →  后端 {API}")

    locked = False
    try:
        acquire_lock()
        locked = True
        run(args)
    except HarnessError as e:
        harness_errors.append(str(e))
        print("\n" + "!" * 78)
        print("[HARNESS ERROR] 装置故障，本次运行**不能**用来判断产品是否合格：")
        print("   ", e)
        print("!" * 78)
    finally:
        # 关键：只有**自己拿到锁**才收尾。没拿到锁说明另一个 E2E 正在跑，
        # 这时候执行 close --all 会把对方的浏览器会话一起关掉，是纯粹的破坏行为。
        if locked:
            ab("close", "--all", out_file=os.path.join(HERE, "_close_all.log"))
            release_lock()

    product_failed = [r for r in results if not r["ok"]]
    with open(os.path.join(HERE, "assertions.json"), "w", encoding="utf-8") as fp:
        json.dump({"passed": len(results) - len(product_failed),
                   "failed": len(product_failed),
                   "harness_errors": harness_errors,
                   "session": SESSION_NAME,
                   "run_log": os.path.basename(RUNLOG),
                   "results": results}, fp, ensure_ascii=False, indent=2)

    print(f"\n===== E2E 断言：{len(results) - len(product_failed)} 通过 / {len(product_failed)} 失败"
          f"；装置错误 {len(harness_errors)} =====")
    finish_runlog()
    if harness_errors:
        return 3
    return 1 if product_failed else 0


def run(args):
    ab("close", "--all", out_file=os.path.join(HERE, "_close_start.log"))

    print("---- ⓪ 装置自检：锁 / 浏览器健康 / 夹具初始态 ----")
    check_browser()
    check_and_reset_fixture(args)

    # ---------------------------------------------------------------- 1 游客看详情
    print("\n---- ① 游客打开在售商品详情：收藏按钮应是可用态，且显示收藏数 ----")
    open_url(f"{FE}/products/{args.on_sale}", wait=7)
    d = read_page(JS_DETAIL, "01_detail_guest", f"{FE}/products/{args.on_sale}")
    record(isinstance(d, dict) and str(args.on_sale) in d.get("url", ""), "游客能打开在售商品详情", d.get("url"))
    record("收藏商品" in (d.get("actions") or ""), "操作区显示「收藏商品」（不是 P5 的禁用占位）", d.get("actions"))
    record("已收藏" not in (d.get("actions") or ""), "游客看到的是未收藏态", d.get("actions"))
    record("0 人收藏" in (d.get("favCount") or ""), "显示当前收藏数 0", d.get("favCount"))
    record(any("收藏人数" in x for x in d.get("descLabels") or []), "详情表格里有「收藏人数」一行", d.get("descLabels"))
    record(d.get("stageNaturalWidth", 0) > 0, "商品主图真实加载（naturalWidth>0，不是破图）", d.get("stageNaturalWidth"))
    shot("01_游客_在售详情_可收藏.png", "游客视角：可收藏 + 收藏数 0")

    # ---------------------------------------------------------------- 2 游客点击收藏 → 引导登录
    print("\n---- ② 未登录点击「收藏商品」：引导去登录并带 redirect ----")
    c = js(JS_CLICK_BUTTON % js_str("收藏商品"), "02_click_fav_guest")
    guard(c, "② 点击收藏")
    record(c.get("clicked") is True, "收藏按钮可点（未登录也能触发→引导登录）", c)
    time.sleep(1.2)  # 坑 ⑦：ElMessage 3s 自动关闭，必须抢在关闭前读
    # 本步断言含"提示文案"（toast 3s 后消失），**不能**靠重新导航自愈，
    # 因此掉线直接升格为装置错误，避免把"页面掉线"记成"提示文案不对"。
    g = read_page(JS_GUEST_DETAIL, "02_after_click",
                  f"{FE}/products/{args.on_sale}", recover=False)
    record("/login" in (g.get("url") or ""), "跳转到登录页", g.get("url"))
    record("redirect" in (g.get("url") or ""), "登录地址带 redirect（登录后能回到详情页）", g.get("url"))
    record("请先登录" in (g.get("msgBox") or ""), "给出「请先登录后再收藏商品」提示", g.get("msgBox"))
    shot("02_游客_点收藏_引导登录.png", "未登录点收藏 → 登录页 + redirect")

    # ---------------------------------------------------------------- 3 登录买家 → 收藏
    print("\n---- ③ 登录后收藏：按钮变「已收藏」、收藏数 0→1 ----")
    lg = js(JS_LOGIN % (js_str(args.buyer), js_str(args.password)), "03_login")
    guard(lg, "③ 登录")
    record(lg.get("ok") is True, "登录表单提交成功", lg)
    time.sleep(4)
    d = read_page(JS_DETAIL, "03_after_login", f"{FE}/products/{args.on_sale}")
    record(str(args.on_sale) in (d.get("url") or ""), "登录后自动回到原商品详情（redirect 生效）", d.get("url"))
    record("收藏商品" in (d.get("actions") or ""), "登录后仍是未收藏态", d.get("actions"))

    c2 = js(JS_CLICK_BUTTON % js_str("收藏商品"), "04_click_fav_login")
    guard(c2, "③ 点击收藏")
    record(c2.get("clicked") is True, "收藏按钮可点（已登录）", c2)
    time.sleep(3)
    d2 = read_page(JS_DETAIL, "04_after_favorite", f"{FE}/products/{args.on_sale}")
    record("已收藏" in (d2.get("actions") or ""), "按钮变为「已收藏」", d2.get("actions"))
    record("1 人收藏" in (d2.get("favCount") or ""), "收藏数变为 1", d2.get("favCount"))
    record("收藏人数" in (d2.get("favCountInTable") or "") and "1" in (d2.get("favCountInTable") or ""),
           "详情表格的收藏人数同步为 1", d2.get("favCountInTable"))
    shot("03_登录后_已收藏_收藏数1.png", "登录并收藏成功：按钮「已收藏」+ 收藏数 1")

    # ---------------------------------------------------------------- 4 我的收藏
    print("\n---- ④ 「我的收藏」：导航入口 + 卡片 + 状态标签 ----")
    open_url(f"{FE}/favorites", wait=5)
    f = read_page(JS_FAVORITES, "05_my_favorites", f"{FE}/favorites")
    record(f.get("cards") == 1, "收藏了 1 件，列表显示 1 张卡片", f.get("cardTitles"))
    record("在售" in " ".join(f.get("statusTags") or []), "卡片带「在售」状态标签", f.get("statusTags"))
    record(len(f.get("masks") or []) == 0, "在售商品没有置灰遮罩（仍可点进详情）", f.get("masks"))
    record("我的收藏" in " ".join(f.get("navItems") or []), "顶部导航出现「我的收藏」入口", f.get("navItems"))
    shot("04_我的收藏_在售条目.png", "我的收藏：1 张在售卡片 + 取消收藏按钮")

    # ---------------------------------------------------------------- 5 取消收藏 → 空状态
    print("\n---- ⑤ 在「我的收藏」里取消收藏 → 空状态 ----")
    c3 = js(JS_CLICK_BUTTON % js_str("取消收藏"), "06_click_remove")
    guard(c3, "⑤ 点击取消收藏")
    record(c3.get("clicked") is True, "卡片上有「取消收藏」按钮", c3)
    time.sleep(1.5)
    cf = js(JS_CONFIRM, "07_confirm_remove")
    guard(cf, "⑤ 确认弹窗")
    record(cf.get("clicked") is True, "取消收藏有二次确认（防误触）", cf)
    time.sleep(3)
    f2 = read_page(JS_FAVORITES, "08_after_remove", f"{FE}/favorites")
    record("你还没有收藏任何商品" in (f2.get("emptyDesc") or ""), "取消后显示空状态文案", f2.get("emptyDesc"))
    shot("05_我的收藏_取消后空状态.png", "取消收藏后的空状态")

    # ---------------------------------------------------------------- 6 失效条目保留
    print("\n---- ⑥ 商品下架 / 售出后，收藏条目保留并标注原因 ----")
    token = api_login(args.buyer, args.password)
    for pid in (args.on_sale, args.to_sold, args.to_off):
        status, body = api_post(f"/products/{pid}/favorite", token)
        record(status == 200, f"在售商品可被收藏（接口）{pid}", f"HTTP={status} {body}")
    # 收藏之后商品状态变化（真实审核/交易链路在 P7/P11，这里直接改库造状态）
    sql(f"UPDATE product SET status='SOLD' WHERE id={args.to_sold};"
        f"UPDATE product SET status='OFF_SHELF' WHERE id={args.to_off};")
    time.sleep(1)

    open_url(f"{FE}/favorites", wait=6)
    f3 = read_page(JS_FAVORITES, "09_my_favorites_with_unavailable", f"{FE}/favorites")
    record(f3.get("cards") == 3, "3 条收藏全部保留（含已售出 / 已下架）", f3.get("cardTitles"))
    masks = f3.get("masks") or []
    record(len(masks) == 2, "2 条失效商品被置灰并显示原因", masks)
    record(any("已售出" in m for m in masks), "已售出条目的原因文案正确", masks)
    record(any("下架" in m for m in masks), "已下架条目的原因文案正确", masks)
    tags = " ".join(f3.get("statusTags") or [])
    record("在售" in tags and "已售出" in tags and "已下架" in tags,
           "三条各自显示真实状态（在售 / 已售出 / 已下架）", f3.get("statusTags"))
    shot("06_我的收藏_失效条目保留.png", "失效条目保留 + 置灰 + 原因文案")

    # ---------------------------------------------------------------- 7 详情页 401（游客）
    print("\n---- ⑦ 详情页三种失败态：401 / 403 / 410 各给不同文案与出路 ----")
    # 先回到一个**真实页面**再清 localStorage：about:blank 上读 localStorage 会 SecurityError
    open_url(f"{FE}/", wait=4)
    cl = js("localStorage.clear(); sessionStorage.clear(); JSON.stringify({cleared: true})", "10_clear_guest")
    guard(cl, "⑦ 清登录态")
    record(cl.get("cleared") is True, "已清空本地登录态（模拟游客）", cl)
    open_url(f"{FE}/products/{args.pending}", wait=5)
    p1 = read_page(JS_DETAIL, "11_detail_401", f"{FE}/products/{args.pending}")
    record("如果你就是发布者" in (p1.get("emptyDesc") or ""),
           "游客直连待审核商品：提示「请先登录后查看」而不是笼统的失败", p1.get("emptyDesc"))
    record("去登录" in " ".join(p1.get("emptyButtons") or []), "失败态给出「去登录」按钮", p1.get("emptyButtons"))
    record(not p1.get("title"), "商品信息零泄漏（没有标题）", p1.get("title"))
    shot("07_详情失败态_401游客_去登录.png", "401 失败态（游客）：去登录")

    # ---------------------------------------------------------------- 8 详情页 403（他人）
    print("\n---- ⑧ 他人访问非公开商品：403 文案 ----")
    open_url(f"{FE}/login", wait=5)
    lg2 = js(JS_LOGIN % (js_str(args.buyer), js_str(args.password)), "12_login_again")
    guard(lg2, "⑧ 再次登录")
    record(lg2.get("ok") is True, "买家再次登录成功（用于验证 403 而非 401）", lg2)
    time.sleep(4)
    open_url(f"{FE}/products/{args.pending}", wait=5)
    p2 = read_page(JS_DETAIL, "13_detail_403", f"{FE}/products/{args.pending}")
    record("只有卖家本人与管理员可以查看" in (p2.get("emptyDesc") or ""),
           "他人访问待审核商品：提示只有卖家与管理员能看", p2.get("emptyDesc"))
    record("去登录" not in " ".join(p2.get("emptyButtons") or []),
           "403 不误导用户去登录（已经登录了）", p2.get("emptyButtons"))
    record(not p2.get("title"), "商品信息零泄漏（没有标题）", p2.get("title"))
    shot("08_详情失败态_403他人.png", "403 失败态（他人登录）：无权查看")

    # ---------------------------------------------------------------- 9 详情页 410（已删除）
    print("\n---- ⑨ 已删除商品：410 文案 ----")
    open_url(f"{FE}/products/{args.deleted}", wait=5)
    p3 = read_page(JS_DETAIL, "14_detail_410", f"{FE}/products/{args.deleted}")
    record("商品不存在或已被删除" in (p3.get("emptyDesc") or ""),
           "已删除商品：提示「商品不存在或已被删除」", p3.get("emptyDesc"))
    shot("09_详情失败态_410已删除.png", "410 失败态（已删除）：商品不存在或已被删除")


if __name__ == "__main__":
    sys.exit(main())
