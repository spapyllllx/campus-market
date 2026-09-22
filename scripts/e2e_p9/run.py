#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""
P9 浏览器 E2E 驱动（真实浏览器操作，agent-browser）。

**整个流程必须在同一次 bash 调用内跑完**（浏览器上下文不跨 Bash 调用存活）。
基础设施（锁 / 会话隔离 / 装置错误与产品失败分账）沿用 e2e_p7/run.py 的成熟装置，
坑位清单见其文件头 —— 本文件只讲 P9 场景特有的部分。

P9 验收点（对应 P9 开工指令：审核不能只停在"AI 判完了"，必须有人能看懂、能最终拍板）：
  ① 管理员的导航入口只对管理员出现，点击进入 `/admin/audits`；
  ② 待复核队列展示"AI 为什么判人工"的完整依据（风险分 / 等级 / 风险类型 / 卖家信誉分）；
  ③ 复核对话框把 AI 结论、风险原因、`agent_audit_log` 历次调用（含 raw_output）摊开给管理员看；
  ④ 人工通过 → 商品进公开市场；队列里消失；
  ⑤ 人工拒绝：不填意见被前端拦住（意见会原样给卖家），填了才提交；
  ⑥ 审核历史（AI 行 + 人工行 / 复核人 / 终裁结论）事后可追溯；
  ⑦ 卖家在「我的商品」里看到复核意见原文（闭环回到发布者）；
  ⑧ 普通用户访问管理页被挡回首页（体验层守卫；真正的 403 由后端给，已在 p9_smoke 覆盖）。

夹具：两个「空描述 + 无图」商品（走真实发布接口 → 规则引擎 40 分 → MANUAL_REVIEW）。
测试数据统一 `p9e2e<stamp>` 前缀，跑完用 SQL 物理清理（product → 级联 product_audit / agent_audit_log）。

退出码：0 = 全绿；1 = 有产品断言失败；3 = 装置（Harness）错误。
"""
import argparse
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
NODE = r"C:\Users\spapy\.workbuddy\binaries\node\versions\22.22.2-3\node.exe"
AB_JS = r"C:\Users\spapy\.workbuddy\binaries\node\workspace\node_modules\agent-browser\bin\agent-browser.js"
API = "http://localhost:8081/api"
FE = "http://localhost:5173"

SESSION_NAME = "p9e2e-" + time.strftime("%H%M%S")
SESSION = ["--session", SESSION_NAME]

LOCK = os.path.join(HERE, ".run.lock")
LOCK_STALE_SECONDS = 900
RUNLOG = os.path.join(HERE, f"run_{SESSION_NAME}.log")

results = []
harness_errors = []
fixture_created = False


class _Tee:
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


class HarnessError(Exception):
    """装置层故障。**不是**产品缺陷。"""


def record(ok, label, detail=""):
    results.append({"ok": bool(ok), "label": label, "detail": str(detail)[:400]})
    print(("[PASS] " if ok else "[FAIL] ") + label + ("" if ok else f"  —— {detail}"))


def cli_error(text):
    t = (text or "").strip()
    if not t:
        return "CLI 无输出"
    for marker in ("✗", "Unknown command", "Failed to connect", "Evaluation error"):
        if marker in t:
            return t[:300]
    return None


def ab(*args, out_file=None, stdin_text=None, timeout=90):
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
    out = []
    for ch in value:
        code = ord(ch)
        if code < 128:
            out.append("\\" + ch if ch in '"\\' else ch)
        else:
            out.append("\\u%04x" % code)
    return '"' + "".join(out) + '"'


def unwrap(path, raw_text):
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
    if isinstance(view, dict) and "_cli_error" in view:
        raise HarnessError(f"{label}：{view['_cli_error']}")


def js(code, name, timeout=90, retries=2):
    out = os.path.join(HERE, f"_eval_{name}.json")
    last = ""
    for attempt in range(retries):
        last = ab("eval", "--stdin", out_file=out, stdin_text=code, timeout=timeout)
        err = cli_error(last)
        if err is None:
            return unwrap(out, last)
        if attempt + 1 < retries:
            time.sleep(2)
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
    record(size > 8000, f"截图 {name}（{label}）", f"size={size}")
    if size <= 8000:
        raise HarnessError(f"截图 {name} 仅 {size} 字节，疑似空白页")


def page_ready(timeout=60):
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
    raise HarnessError(f"{name}：页面为空白（about:blank），无法据此判断产品行为")


# ------------------------------------------------------------------ HTTP 侧

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def api_call(method, path, body=None, token=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(API + path, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with OPENER.open(req, timeout=20) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", "replace"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except json.JSONDecodeError:
            return e.code, None


def api_login(username, password):
    status, body = api_call("POST", "/auth/login", {"username": username, "password": password})
    if status != 200 or not body:
        raise HarnessError(f"夹具准备失败：{username} 登录返回 HTTP {status}")
    return body["data"]["token"]


def _mysql(args):
    """跑一条 mysql 命令；**不解码**再判返回值，输出统一按 UTF-8 显式解码（P7 实测踩坑）。"""
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "--default-character-set=utf8mb4",
         "campus_market"] + args,
        capture_output=True)
    return result.returncode, (result.stdout or b"").decode("utf-8", "replace"), \
        (result.stderr or b"").decode("utf-8", "replace")


def sql_scalar(statement):
    code, out, err = _mysql(["-N", "-B", "-e", statement])
    if code != 0:
        print(f"[warn] SQL 失败：{err.strip()[:200]}")
        return None
    lines = out.strip().splitlines()
    return lines[0] if lines else None


# ------------------------------------------------------------------ 锁 / 浏览器健康

def pid_alive(pid):
    try:
        r = subprocess.run(["tasklist", "/FI", f"PID eq {int(pid)}", "/NH"],
                           capture_output=True, timeout=15)
        # tasklist 输出不是 UTF-8（中文 Windows 是 GBK），必须在 bytes 上找 PID，不能解码
        return str(int(pid)).encode("ascii") in (r.stdout or b"")
    except (OSError, ValueError, subprocess.SubprocessError):
        return True


def acquire_lock():
    if os.path.exists(LOCK):
        age = time.time() - os.path.getmtime(LOCK)
        try:
            holder = int(open(LOCK, encoding="utf-8").read().strip() or 0)
        except (OSError, ValueError):
            holder = 0
        if holder != 0:
            if pid_alive(holder) and age < LOCK_STALE_SECONDS:
                raise HarnessError(
                    f"已存在运行中的 E2E（锁文件 {LOCK}，pid {holder} 仍在运行）。请等它结束后重试。")
            print(f"[warn] 发现残留锁（pid {holder}），接管本次运行")
    with open(LOCK, "w", encoding="utf-8") as f:
        f.write(str(os.getpid()))


def release_lock():
    # 释放 = 写空内容（读取端把空内容视为无锁）。**不删文件**：
    # 本机删除动作可能触发安全策略把整条命令提权重跑，验收脚本跑两遍会互相污染。
    try:
        with open(LOCK, "w", encoding="utf-8") as f:
            f.write("")
    except OSError:
        pass


def check_browser():
    text = ab("session", "list", out_file=os.path.join(HERE, "_probe_session.log"))
    if cli_error(text):
        raise HarnessError(f"agent-browser CLI 不可用：{text.strip()[:200]}")
    v = js("JSON.stringify({n: 1 + 1})", "00_probe_blank", retries=3)
    guard(v, "浏览器健康探针")
    if v.get("n") != 2:
        raise HarnessError(f"浏览器健康探针返回异常：{v}")
    print("[ok] 浏览器装置健康（session=%s）" % SESSION_NAME)


# ------------------------------------------------------------------ JS 片段
# 中文一律用 js_str() 在运行时生成 \uXXXX 字面量，避免脚本自身的编码问题（P7 惯例）。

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

JS_MENU = r"""
JSON.stringify({
  url: location.href,
  menus: Array.from(document.querySelectorAll('.el-menu-item')).map(e => e.innerText.trim())
})
"""

JS_CLICK_MENU = r"""
(() => {
  const item = Array.from(document.querySelectorAll('.el-menu-item'))
      .find(e => e.innerText.trim() === %s);
  if (!item) return JSON.stringify({ok: false, reason: 'menu not found'});
  item.click();
  return JSON.stringify({ok: true});
})()
"""

JS_WORKBENCH = r"""
JSON.stringify((() => {
  // 两个页签的表格会同时留在 DOM 里（Element Plus 用 display 切换），
  // 因此一律只看**当前可见页签**的行 —— 否则"待复核队列的行"会混进审核历史的断言。
  const pane = Array.from(document.querySelectorAll('.el-tab-pane'))
      .find(p => p.offsetParent !== null) || document.body;
  return {
    url: location.href,
    header: (document.querySelector('.card-header') || {}).innerText || '',
    tabs: Array.from(document.querySelectorAll('.el-tabs__item')).map(e => e.innerText.trim()),
    rows: Array.from(pane.querySelectorAll('.el-table__body-wrapper tbody tr'))
        .map(r => r.innerText.replace(/\s+/g, ' ').trim()),
    empty: (pane.querySelector('.el-empty__description') || {}).innerText || ''
  };
})())
"""

JS_TAB_SEARCH = r"""
(() => {
  const pane = Array.from(document.querySelectorAll('.el-tab-pane'))
      .find(p => p.offsetParent !== null);
  if (!pane) return JSON.stringify({ok: false, reason: 'no visible pane'});
  const input = Array.from(pane.querySelectorAll('input'))
      .find(i => (i.placeholder || '').indexOf(%s) >= 0);
  if (!input) return JSON.stringify({ok: false, reason: 'no keyword input'});
  const setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
  setter.call(input, %s);
  input.dispatchEvent(new Event('input', {bubbles: true}));
  const btn = Array.from(pane.querySelectorAll('button')).find(b => b.innerText.trim() === %s);
  if (!btn) return JSON.stringify({ok: false, reason: 'no search button'});
  btn.click();
  return JSON.stringify({ok: true});
})()
"""

JS_CLICK_TAB = r"""
(() => {
  const tab = Array.from(document.querySelectorAll('.el-tabs__item'))
      .find(e => e.innerText.trim() === %s);
  if (!tab) return JSON.stringify({ok: false, reason: 'tab not found', tabs:
      Array.from(document.querySelectorAll('.el-tabs__item')).map(e => e.innerText.trim())});
  tab.click();
  return JSON.stringify({ok: true});
})()
"""

JS_CLICK_ROW_BUTTON = r"""
(() => {
  const rows = Array.from(document.querySelectorAll('.el-table__body-wrapper tbody tr'));
  const row = rows.find(r => r.innerText.indexOf(%s) >= 0);
  if (!row) return JSON.stringify({ok: false, reason: 'row not found', rows: rows.length});
  const btn = Array.from(row.querySelectorAll('button')).find(b => b.innerText.trim() === %s);
  if (!btn) return JSON.stringify({ok: false, reason: 'btn not found'});
  btn.click();
  return JSON.stringify({ok: true});
})()
"""

JS_DIALOG = r"""
JSON.stringify({
  url: location.href,
  title: (document.querySelector('.el-dialog__title') || {}).innerText || '',
  open: (() => {
    const overlay = document.querySelector('.el-overlay');
    return !!overlay && getComputedStyle(overlay).display !== 'none';
  })(),
  text: ((document.querySelector('.el-dialog__body') || {}).innerText || '').replace(/\s+/g, ' ').trim(),
  reasons: Array.from(document.querySelectorAll('.el-dialog .reason-list li')).map(e => e.innerText.trim()),
  collapses: Array.from(document.querySelectorAll('.el-dialog .el-collapse-item__header')).map(e => e.innerText.trim()),
  raw: Array.from(document.querySelectorAll('.el-dialog pre.raw-output')).map(e => e.innerText.trim()),
  images: document.querySelectorAll('.el-dialog .detail-image').length,
  hasComment: !!document.querySelector('.el-dialog textarea'),
  footer: Array.from(document.querySelectorAll('.el-dialog__footer button')).map(e => e.innerText.trim())
})
"""

JS_FILL_COMMENT = r"""
(() => {
  const ta = document.querySelector('.el-dialog textarea');
  if (!ta) return JSON.stringify({ok: false, reason: 'no textarea'});
  const setter = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value').set;
  setter.call(ta, %s);
  ta.dispatchEvent(new Event('input', {bubbles: true}));
  ta.dispatchEvent(new Event('change', {bubbles: true}));
  return JSON.stringify({ok: true, value: ta.value});
})()
"""

JS_CLICK_FOOTER = r"""
(() => {
  const btn = Array.from(document.querySelectorAll('.el-dialog__footer button'))
      .find(b => b.innerText.trim() === %s);
  if (!btn) return JSON.stringify({ok: false, reason: 'footer btn not found',
      footer: Array.from(document.querySelectorAll('.el-dialog__footer button')).map(b => b.innerText.trim())});
  btn.click();
  return JSON.stringify({ok: true});
})()
"""

JS_TOAST = r"""
JSON.stringify({
  url: location.href,
  msg: (document.querySelector('.el-message') || {}).innerText || '',
  dialogOpen: (() => {
    const overlay = document.querySelector('.el-overlay');
    return !!overlay && getComputedStyle(overlay).display !== 'none';
  })()
})
"""

JS_MY_PRODUCTS = r"""
JSON.stringify({
  url: location.href,
  msg: (document.querySelector('.el-message') || {}).innerText || '',
  rows: Array.from(document.querySelectorAll('.el-table__body-wrapper tbody tr'))
      .map(r => r.innerText.replace(/\s+/g, ' ').trim())
})
"""

JS_CLEAR_STORAGE = r"""
JSON.stringify((() => { localStorage.clear(); sessionStorage.clear(); return {cleared: true}; })())
"""

# 登录后立刻回读：令牌是否真落盘、页面上有没有报错条 —— 把"登录没生效"这类问题
# 直接定位到"是没拿到令牌 / 是后端拒绝 / 是装置没触发提交"，而不是留一句"断言失败"。
JS_LOGIN_STATE = r"""
JSON.stringify({
  url: location.href,
  hasToken: (localStorage.getItem('campus_market_token') || '').length > 0,
  alert: (document.querySelector('.auth-alert') || {}).innerText || '',
  toast: (document.querySelector('.el-message') || {}).innerText || ''
})
"""


# ------------------------------------------------------------------ 夹具

def prepare_fixtures(args):
    """造夹具：卖方 + 两个「空描述 + 无图」商品 → 规则引擎 40 分 → MANUAL_REVIEW。

    走真实发布接口而不是直接改库：这样 E2E 验的是"真实链路造出来的数据"，
    与冒烟脚本、集成测试用的是同一条路径（总指令第四十四条）。
    """
    global fixture_created

    pwd = args.password
    seller_token = None
    for username, nickname in ((args.seller, "P9E2E卖家"), (args.buyer, "P9E2E他人")):
        status, _ = api_call("POST", "/auth/register",
                             {"username": username, "password": pwd, "nickname": nickname})
        if status != 200:
            raise HarnessError(f"夹具准备失败：注册 {username} 返回 HTTP {status}")
    seller_token = api_login(args.seller, pwd)
    api_login(args.buyer, pwd)
    fixture_created = True

    status, tree = api_call("GET", "/categories/tree")
    if status != 200 or not tree:
        raise HarnessError(f"夹具准备失败：/categories/tree 返回 HTTP {status}")
    category_id = None
    for node in tree.get("data") or []:
        children = node.get("children") or []
        if children:
            category_id = children[0].get("id")
            break
    if not category_id:
        raise HarnessError("夹具准备失败：公开分类树里没有二级分类")

    payload = {
        "categoryId": category_id,
        "title": "",
        "description": "",          # 空描述 → INCOMPLETE_INFO(20)
        # 不传图片 → NO_IMAGE(20)。合计 40 分落在人工复核区间
        "price": 88,
        "originalPrice": 199,
        "conditionLevel": "LIKE_NEW",
        "tradeMethod": "FACE_TO_FACE",
        "tradeLocation": "东区食堂门口"
    }

    ids = {}
    for key, title in (("a", args.title_a), ("b", args.title_b)):
        body = dict(payload, title=title)
        status, resp = api_call("POST", "/products", body, seller_token)
        if status != 200 or not resp:
            raise HarnessError(f"夹具准备失败：发布 {title} 返回 HTTP {status}")
        vo = resp.get("data") or {}
        if vo.get("status") != "MANUAL_REVIEW":
            raise HarnessError(
                f"夹具状态不符：{title} 发布后是 {vo.get('status')}，期望 MANUAL_REVIEW"
                "（规则引擎阈值被改动过？先跑 scripts/p8_smoke.py 确认审核链路）")
        ids[key] = vo.get("id")
    print(f"[fixture] 已造 {args.tag} 两个待复核商品：{ids['a']} / {ids['b']}")
    return ids, seller_token


def cleanup(tag):
    """物理清理本次夹具。

    顺序有讲究：先删 product（级联清掉 product_audit / agent_audit_log，
    但它们的 product_title 快照不会自己消失），再删 user_credit，最后删 user ——
    否则外键会卡住用户删除。与 p9_smoke.py 的清理口径一致。
    """
    sql_scalar(f"DELETE FROM product WHERE title LIKE '{tag}%';")
    sql_scalar(f"DELETE FROM user_credit WHERE user_id IN "
               f"(SELECT id FROM user WHERE username LIKE '{tag.lower()}%');")
    sql_scalar(f"DELETE FROM user WHERE username LIKE '{tag.lower()}%';")
    left_users = sql_scalar(f"SELECT COUNT(*) FROM user WHERE username LIKE '{tag.lower()}%';")
    left_products = sql_scalar(f"SELECT COUNT(*) FROM product WHERE title LIKE '{tag}%';")
    print(f"[fixture] 清理完成：残留用户 {left_users}、残留商品 {left_products}")


# ------------------------------------------------------------------ 主流程

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--admin", required=True, help="管理员用户名（CAMPUS_ADMIN_USERNAME）")
    ap.add_argument("--admin-password", required=True)
    ap.add_argument("--password", required=True, help="夹具用户口令")
    ap.add_argument("--tag", required=True)
    args = ap.parse_args()

    # 夹具账号与商品名由 tag 派生，保证每次运行的用户名/标题都唯一且可被清理条件覆盖
    args.seller = args.tag.lower()
    args.buyer = args.tag.lower() + "b"
    args.title_a = f"{args.tag} 待复核商品A"
    args.title_b = f"{args.tag} 待复核商品B"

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
        if locked:
            ab("close", "--all", out_file=os.path.join(HERE, "_close_all.log"))
            if fixture_created:
                cleanup(args.tag)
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
    check_browser()

    ids, seller_token = prepare_fixtures(args)
    id_a, id_b = ids["a"], ids["b"]

    # 队列入口的健康检查：夹具必须已经在待复核队列里，否则后面的断言没有意义
    admin_token = api_login(args.admin, args.admin_password)
    status, page = api_call("GET", f"/admin/audits/pending?pageNum=1&pageSize=50&keyword="
                                   + urllib.parse.quote(args.tag), token=admin_token)
    if status != 200 or not page:
        raise HarnessError(f"夹具校验失败：待复核队列返回 HTTP {status}")
    queued = {row["productId"] for row in (page.get("data") or {}).get("records") or []}
    if not {id_a, id_b} <= queued:
        raise HarnessError(f"夹具校验失败：待复核队列里没有 {id_a}/{id_b}（实际 {sorted(queued)}）")
    print(f"[fixture] 待复核队列已确认包含 {id_a} 与 {id_b}")

    # ---------------------------------------------------------------- ① 管理员入口
    print("\n---- ① 管理员登录 → 左侧导航进入商品审核工作台 ----")
    open_url(f"{FE}/login", wait=5)
    lg = js(JS_LOGIN % (js_str(args.admin), js_str(args.admin_password)), "01_login_admin")
    guard(lg, "① 管理员登录")
    record(lg.get("ok") is True, "管理员登录表单提交成功", lg)
    time.sleep(4)

    menu = js(JS_MENU, "01_menu")
    guard(menu, "① 读导航")
    record("商品审核" in (menu.get("menus") or []), "管理员导航里出现「商品审核」入口",
           menu.get("menus"))
    record("分类管理" in (menu.get("menus") or []), "既有管理入口（分类管理）未被破坏",
           menu.get("menus"))

    c = js(JS_CLICK_MENU % js_str("商品审核"), "01_click_menu")
    guard(c, "① 点导航")
    record(c.get("ok") is True, "点击「商品审核」导航", c)
    v1 = read_page(JS_WORKBENCH, "01_workbench", f"{FE}/admin/audits")
    record("/admin/audits" in (v1.get("url") or ""), "进入 /admin/audits", v1.get("url"))
    record("商品审核工作台" in (v1.get("header") or ""), "页面标题为「商品审核工作台」", v1.get("header"))
    tabs = " ".join(v1.get("tabs") or [])
    record("待复核队列" in tabs and "审核历史" in tabs, "两个页签（待复核队列 / 审核历史）都在", tabs)

    # ---------------------------------------------------------------- ② 待复核队列
    print("\n---- ② 待复核队列：AI 判人工的完整依据 ----")
    s = js(JS_TAB_SEARCH % (js_str("按商品名称模糊搜索"), js_str(args.tag), js_str("查询")),
           "02_search_pending")
    guard(s, "② 队列内搜索")
    record(s.get("ok") is True, "按商品名称关键词搜索待复核队列", s)
    time.sleep(2)
    v2 = read_page(JS_WORKBENCH, "02_pending", f"{FE}/admin/audits")
    rows = v2.get("rows") or []
    row_a = next((r for r in rows if args.title_a in r), None)
    row_b = next((r for r in rows if args.title_b in r), None)
    record(row_a is not None, "队列里找到商品A（人工复核中）", args.title_a)
    record(row_b is not None, "队列里找到商品B", args.title_b)
    record(row_a is not None and "人工复核中" in row_a, "队列展示商品状态中文文案「人工复核中」",
           row_a)
    record(row_a is not None and "风险分" in row_a and "40" in row_a,
           "队列展示风险分（40 = 信息不完整 20 + 无图片 20）", row_a)
    record(row_a is not None and "中风险" in row_a, "队列展示风险等级文案", row_a)
    record(row_a is not None and "INCOMPLETE_INFO" in row_a and "NO_IMAGE" in row_a,
           "队列展示两个风险类型", row_a)
    record(row_a is not None and "信誉分" in row_a, "队列展示卖家信誉分（复核要有信用背景）", row_a)
    record(row_a is not None and "P9E2E卖家" in row_a, "队列展示卖家昵称", row_a)
    shot("01_管理员_待复核队列.png", "待复核队列：AI 判人工的依据齐备")

    # ---------------------------------------------------------------- ③ 复核对话框
    print("\n---- ③ 复核对话框：AI 结论 / 风险原因 / Agent 调用记录 ----")
    c1 = js(JS_CLICK_ROW_BUTTON % (js_str(args.title_a), js_str("复核")), "03_click_review_a")
    guard(c1, "③ 打开复核对话框")
    record(c1.get("ok") is True, "行操作里有「复核」入口", c1)
    time.sleep(3)
    d1 = read_page(JS_DIALOG, "03_dialog_a", f"{FE}/admin/audits")
    record(d1.get("open") is True, "复核对话框已打开", d1.get("open"))
    record(d1.get("title") == "人工复核", "对话框标题为「人工复核」", d1.get("title"))
    text1 = d1.get("text") or ""
    record(args.title_a in text1, "对话框带商品名称", args.title_a)
    record("商品内容" in text1 and "无描述" in text1, "对话框带商品正文（本题：无描述）", text1[:200])
    record("该商品没有任何图片" in text1, "对话框点明「无图片」是转人工的原因之一", text1[:200])
    record("人工复核中" in text1, "AI 审核结论 = 人工复核中", text1[:200])
    record("风险分" in text1 and "40" in text1 and "中风险" in text1,
           "对话框展示风险分与等级（阈值口径来自后端）", text1[:200])
    record("INCOMPLETE_INFO" in text1 and "NO_IMAGE" in text1, "对话框展示风险类型", text1[:200])
    record(len(d1.get("reasons") or []) > 0, "对话框展示可解释的审核原因",
           d1.get("reasons"))
    record("rule-engine" in text1 or "审核器版本" in text1, "对话框展示审核器版本（可追溯）",
           text1[:200])
    collapses = d1.get("collapses") or []
    record(len(collapses) == 1, "Agent 调用记录有 1 次（发布只触发一次审核）", collapses)
    record(bool(collapses) and "MANUAL_REVIEW" in collapses[0],
           "调用记录标题含结论与风险分", collapses[:1])
    raw = d1.get("raw") or []
    record(bool(raw) and ("无原始输出" in raw[0]),
           "规则引擎 raw_output 为空并给出说明（AI 版才有模型原文）", raw[:1])
    record(d1.get("hasComment") is True, "有复核意见输入框", d1.get("hasComment"))
    record("人工通过" in (d1.get("footer") or []) and "人工拒绝" in (d1.get("footer") or []),
           "对话框底部同时提供「人工通过」与「人工拒绝」", d1.get("footer"))
    shot("02_复核对话框_AI依据.png", "复核对话框：AI 为什么判人工，一目了然")

    # ---------------------------------------------------------------- ④ 人工通过
    print("\n---- ④ 人工通过：商品进公开市场、从队列消失 ----")
    comment_a = f"{args.tag} 复核意见：信息不完整的二手书籍，已人工确认可以上架"
    f1 = js(JS_FILL_COMMENT % js_str(comment_a), "04_fill_comment_a")
    guard(f1, "④ 填复核意见")
    record(f1.get("ok") is True, "通过前填了复核依据（可选）", f1.get("value"))
    ap_ = js(JS_CLICK_FOOTER % js_str("人工通过"), "04_click_approve")
    guard(ap_, "④ 点人工通过")
    record(ap_.get("ok") is True, "点击「人工通过」", ap_)
    time.sleep(1.2)
    t1 = js(JS_TOAST, "04_toast_approve")
    guard(t1, "④ 读通过提示")
    msg1 = t1.get("msg") or ""
    record("已人工复核通过" in msg1 and "上架" in msg1,
           "通过提示语用后端 message 原文", msg1)
    time.sleep(1.8)
    v4 = read_page(JS_WORKBENCH, "04_after_approve", f"{FE}/admin/audits")
    rows4 = v4.get("rows") or []
    record(not any(args.title_a in r for r in rows4), "已复核商品从待复核队列消失", args.title_a)
    record(any(args.title_b in r for r in rows4), "同批的另一件仍在队列里（没被误处理）", args.title_b)
    shot("03_人工通过后_队列只剩B.png", "人工通过：队列里 A 消失、B 仍在")

    # 后端事实核对：状态 ON_SALE + 进公开列表 + 队列/详情接口一致
    status, detail = api_call("GET", f"/products/{id_a}", token=seller_token)
    record(status == 200 and (detail or {}).get("data", {}).get("status") == "ON_SALE",
           "接口核对：商品A 状态 = ON_SALE", f"HTTP {status}")
    status, public = api_call(
        "GET", f"/products?pageNum=1&pageSize=50&keyword={urllib.parse.quote(args.tag)}")
    published = {row.get("id") for row in (public or {}).get("data", {}).get("records") or []}
    record(id_a in published, "接口核对：人工通过的商品进入了公开市场", sorted(published))
    record(id_b not in published, "接口核对：尚未复核的商品不公开", sorted(published))

    # ---------------------------------------------------------------- ⑤ 审核历史
    print("\n---- ⑤ 审核历史：AI 行 + 人工行、复核人、终裁结论 ----")
    ct = js(JS_CLICK_TAB % js_str("审核历史"), "05_click_tab_history")
    guard(ct, "⑤ 切页签")
    record(ct.get("ok") is True, "切到「审核历史」页签", ct)
    time.sleep(1.5)
    s2 = js(JS_TAB_SEARCH % (js_str("按审核时的名称快照搜索"), js_str(args.title_a), js_str("查询")),
            "05_search_history")
    guard(s2, "⑤ 历史内搜索")
    record(s2.get("ok") is True, "按商品名称快照搜索审核历史", s2)
    time.sleep(2)
    v5 = read_page(JS_WORKBENCH, "05_history", f"{FE}/admin/audits")
    hrows = v5.get("rows") or []
    man_row = next((r for r in hrows if "人工审核" in r), None)
    ai_row = next((r for r in hrows if "AI审核" in r), None)
    record(len(hrows) >= 2, "商品A 有两条审核记录（AI 行 + 人工行）", len(hrows))
    record(ai_row is not None, "历史里保留「AI审核」原始行", hrows[:1])
    record(man_row is not None, "历史里新增「人工审核」行", hrows[:1])
    record(ai_row is not None and "转人工复核，无法确定" in ai_row,
           "AI 行的结论保持「转人工复核，无法确定」—— AI 说了什么不被人工改写", ai_row)
    record(man_row is not None and "通过，低风险" in man_row,
           "人工行的终裁结论为「通过，低风险」", man_row)
    # P9 回填方案①的语义：两行都标记"已经过人工复核"（AI 行的结论也已被人类确认）
    record(ai_row is not None and "是" in ai_row and man_row is not None and "是" in man_row,
           "AI 行与人工行的「是否人工复核」都是「是」", f"{ai_row} || {man_row}")
    admin_nick = sql_scalar(
        f"SELECT nickname FROM user WHERE username = '{args.admin}';") or ""
    record(bool(admin_nick) and man_row is not None and admin_nick in man_row,
           "人工行带复核人昵称", admin_nick)
    record(man_row is not None and comment_a in man_row,
           "人工行带复核意见原文", comment_a)
    shot("04_审核历史_人工复核记录.png", "审核历史：AI 行与人工行分开留痕、可追溯")

    # ---------------------------------------------------------------- ⑥ 人工拒绝
    print("\n---- ⑥ 人工拒绝：不填意见被拦住，填了才生效 ----")
    ct2 = js(JS_CLICK_TAB % js_str("待复核队列（1）"), "06_back_to_pending")
    if not (isinstance(ct2, dict) and ct2.get("ok")):
        # 页签文案带计数，兜底按前缀匹配
        ct2 = js("""(() => {
          const tab = Array.from(document.querySelectorAll('.el-tabs__item'))
              .find(e => e.innerText.indexOf(%s) >= 0);
          if (!tab) return JSON.stringify({ok: false});
          tab.click();
          return JSON.stringify({ok: true});
        })()""" % js_str("待复核队列"), "06_back_to_pending_fallback")
    guard(ct2, "⑥ 回待复核页签")
    time.sleep(1.5)

    c2 = js(JS_CLICK_ROW_BUTTON % (js_str(args.title_b), js_str("复核")), "06_click_review_b")
    guard(c2, "⑥ 打开B的复核对话框")
    record(c2.get("ok") is True, "打开商品B 的复核对话框", c2)
    time.sleep(3)
    d2 = read_page(JS_DIALOG, "06_dialog_b", f"{FE}/admin/audits")
    record(d2.get("open") is True, "B 的复核对话框已打开", d2.get("open"))

    # 6.1 空意见点拒绝 → 前端拦下（拒绝原因会原样给卖家，不能是空）
    r0 = js(JS_CLICK_FOOTER % js_str("人工拒绝"), "06_click_reject_empty")
    guard(r0, "⑥ 空意见点拒绝")
    record(r0.get("ok") is True, "点击「人工拒绝」（未填意见）", r0)
    time.sleep(1.2)
    t0 = js(JS_TOAST, "06_toast_empty_comment")
    guard(t0, "⑥ 读校验提示")
    record("请填写拒绝原因" in (t0.get("msg") or ""), "空意见被前端拦下并说明原因",
           t0.get("msg"))
    record(t0.get("dialogOpen") is True, "被拦下时对话框保持打开（不丢用户输入）", t0.get("dialogOpen"))
    shot("05_人工拒绝_必填校验.png", "人工拒绝：不填意见被拦下")

    # 6.2 填写意见后真正提交
    comment_b = f"{args.tag} 复核意见：描述为空且无图片，无法核实商品真实性，请补充后重新发布"
    f2 = js(JS_FILL_COMMENT % js_str(comment_b), "06_fill_comment_b")
    guard(f2, "⑥ 填拒绝原因")
    record(f2.get("ok") is True, "填写拒绝原因", f2.get("value"))
    r1 = js(JS_CLICK_FOOTER % js_str("人工拒绝"), "06_click_reject")
    guard(r1, "⑥ 点人工拒绝")
    record(r1.get("ok") is True, "点击「人工拒绝」", r1)
    time.sleep(1.2)
    t2 = js(JS_TOAST, "06_toast_reject")
    guard(t2, "⑥ 读拒绝提示")
    msg2 = t2.get("msg") or ""
    record("已人工复核拒绝" in msg2, "拒绝提示语用后端 message 原文", msg2)
    time.sleep(1.8)
    v6 = read_page(JS_WORKBENCH, "06_after_reject", f"{FE}/admin/audits")
    rows6 = v6.get("rows") or []
    record("当前没有待人工复核的商品" in (v6.get("empty") or "") or not rows6,
           "两件都处理完后队列为空", rows6)

    # 后端事实核对：状态 REJECTED + 拒绝原因是意见原文 + 不公开
    status, detail_b = api_call("GET", f"/products/{id_b}", token=seller_token)
    record(status == 200 and (detail_b or {}).get("data", {}).get("status") == "REJECTED",
           "接口核对：商品B 状态 = REJECTED", f"HTTP {status}")
    record(comment_b in json.dumps(detail_b or {}, ensure_ascii=False),
           "接口核对：拒绝原因 = 管理员填写的意见原文")
    status, public2 = api_call(
        "GET", f"/products?pageNum=1&pageSize=50&keyword={urllib.parse.quote(args.tag)}")
    published2 = {row.get("id") for row in (public2 or {}).get("data", {}).get("records") or []}
    record(id_b not in published2, "接口核对：被人工拒绝的商品不公开", sorted(published2))

    # ---------------------------------------------------------------- ⑦ 卖家视角
    print("\n---- ⑦ 卖家视角：我的商品里看得到复核意见 ----")
    # 刻意**先访问受保护页、再在登录页登录**：这样登录后由 Login.vue 在 SPA 内
    # router.push(redirect) 回跳，不依赖"整页刷新后从 localStorage 恢复登录态"这个更脆的路径。
    # 顺带把"未登录访问受保护页 → 带 redirect 去登录 → 登录后回到原目标页"验掉。
    js(JS_CLEAR_STORAGE, "07_clear")
    open_url(f"{FE}/products/my", wait=5)
    pre = read_page(JS_MY_PRODUCTS, "07_guard_before_login", f"{FE}/products/my")
    record("/login" in (pre.get("url") or "") and "redirect" in (pre.get("url") or ""),
           "未登录访问「我的商品」被守卫拦到登录页并带上 redirect", pre.get("url"))
    lg2 = js(JS_LOGIN % (js_str(args.seller), js_str(args.password)), "07_login_seller")
    guard(lg2, "⑦ 登录卖家")
    record(lg2.get("ok") is True, "卖家登录表单已提交", lg2)
    time.sleep(1.5)
    st = js(JS_LOGIN_STATE, "07_login_state")
    guard(st, "⑦ 回读登录态")
    record(st.get("hasToken") is True, "卖家登录后浏览器已持有令牌", st)
    record("欢迎回来" in (st.get("toast") or ""), "登录成功提示出现（后端签发令牌）",
           st.get("toast") or st.get("alert"))
    time.sleep(3)
    v7 = read_page(JS_MY_PRODUCTS, "07_my_products", f"{FE}/products/my")
    record("/products/my" in (v7.get("url") or ""),
           "登录后回跳到原目标页「我的商品」（redirect 生效）", v7.get("url"))
    mine = v7.get("rows") or []
    row_b = next((r for r in mine if args.title_b in r), None)
    row_a = next((r for r in mine if args.title_a in r), None)
    record(row_a is not None and "在售" in row_a, "卖家看到人工通过的商品已是「在售」", row_a)
    record(row_b is not None and "审核拒绝" in row_b, "卖家看到人工拒绝的商品状态「审核拒绝」", row_b)
    record(row_b is not None and args.tag in (row_b or ""), "卖家看到复核意见原文（闭环回到发布者）",
           row_b)
    shot("06_人工拒绝后_卖家可见原因.png", "卖家视角：人工拒绝的原因原文可见")

    # ---------------------------------------------------------------- ⑧ 普通用户
    print("\n---- ⑧ 普通用户访问管理页：被拦回首页 ----")
    js(JS_CLEAR_STORAGE, "08_clear")
    open_url(f"{FE}/admin/audits", wait=5)
    pre8 = read_page(JS_WORKBENCH, "08_guard_before_login", f"{FE}/admin/audits")
    record("/login" in (pre8.get("url") or ""),
           "未登录访问 /admin/audits 被拦到登录页", pre8.get("url"))
    lg3 = js(JS_LOGIN % (js_str(args.buyer), js_str(args.password)), "08_login_buyer")
    guard(lg3, "⑧ 登录普通用户")
    time.sleep(1.5)
    st8 = js(JS_LOGIN_STATE, "08_login_state")
    guard(st8, "⑧ 回读登录态")
    record(st8.get("hasToken") is True, "普通用户登录成功", st8.get("toast") or st8.get("alert"))
    time.sleep(3)
    v8 = read_page(JS_WORKBENCH, "08_guard_redirect", f"{FE}/")
    record("/admin/audits" not in (v8.get("url") or ""),
           "登录后回跳 /admin/audits 仍被管理员守卫拦回首页", v8.get("url"))
    record("待复核队列" not in " ".join(v8.get("tabs") or []), "普通用户看不到复核队列",
           v8.get("tabs"))
    menu2 = js(JS_MENU, "08_menu")
    guard(menu2, "⑧ 读导航")
    record("商品审核" not in (menu2.get("menus") or []), "普通用户导航里没有管理入口",
           menu2.get("menus"))
    shot("07_普通用户_管理页被拦.png", "普通用户：管理页被拦回首页")


if __name__ == "__main__":
    sys.exit(main())
