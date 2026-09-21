#!/usr/bin/env python3
# -*- coding: utf-8 -*-
r"""
P7 浏览器 E2E 驱动（真实浏览器操作，agent-browser）。

**整个流程必须在同一次 bash 调用内跑完**（浏览器上下文不跨 Bash 调用存活）。
基础设施（锁 / 会话隔离 / 装置错误与产品失败分账）沿用 e2e_p6/run.py 的成熟装置，
坑位清单见其文件头 —— 本文件只讲 P7 场景特有的部分。

P7 验收点（对应 P7 开工指令：审核不是孤立功能，而是业务链的一环）：
  ① 卖家在发布页真实填写表单提交（含 el-cascader 选分类）→ 后端同步审核；
  ② 干净内容：提示「通过」，我的商品显示「在售」；
  ③ 违禁词内容：提示「未通过」，我的商品显示「审核拒绝」+ 拒绝原因；
  ④ 「审核记录」对话框展示每次审核的结论 / 来源 / 意见（P7 新增接口的真实 UI）；
  ⑤ 买家视角：干净商品详情可见（公开市场），违禁商品详情 403（审核把住了门）。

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

SESSION_NAME = "p7e2e-" + time.strftime("%H%M%S")
SESSION = ["--session", SESSION_NAME]

LOCK = os.path.join(HERE, ".run.lock")
LOCK_STALE_SECONDS = 480
RUNLOG = os.path.join(HERE, f"run_{SESSION_NAME}.log")

results = []
harness_errors = []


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


def api_login(username, password):
    body = json.dumps({"username": username, "password": password}).encode()
    req = urllib.request.Request(API + "/auth/login", data=body, method="POST")
    req.add_header("Content-Type", "application/json")
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(req, timeout=15) as resp:
        return json.loads(resp.read().decode())["data"]["token"]


def api_get(path, token=None):
    req = urllib.request.Request(API + path)
    if token:
        req.add_header("Authorization", "Bearer " + token)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    with opener.open(req, timeout=15) as resp:
        return json.loads(resp.read().decode())


def pid_alive(pid):
    try:
        r = subprocess.run(["tasklist", "/FI", f"PID eq {int(pid)}", "/NH"],
                           capture_output=True, timeout=15)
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
            alive = pid_alive(holder)
            if alive and age < LOCK_STALE_SECONDS:
                raise HarnessError(
                    f"已存在运行中的 E2E（锁文件 {LOCK}，pid {holder} 仍在运行）。请等它结束后重试。")
            print(f"[warn] 发现残留锁（pid {holder}），接管本次运行")
    with open(LOCK, "w", encoding="utf-8") as f:
        f.write(str(os.getpid()))


def release_lock():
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

# 文本类字段一次填完：标题 / 描述 / 售价 / 交易地点（都按 el-form-item 的 label 文本定位）
JS_FILL_TEXT = r"""
(() => {
  const set2 = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
  const seta = Object.getOwnPropertyDescriptor(window.HTMLTextAreaElement.prototype, 'value').set;
  const fill = (el, v) => {
    (el.tagName === 'TEXTAREA' ? seta : set2).call(el, v);
    el.dispatchEvent(new Event('input', {bubbles: true}));
    el.dispatchEvent(new Event('change', {bubbles: true}));
  };
  const items = Array.from(document.querySelectorAll('.el-form-item'));
  const byLabel = (kw) => items.find(i => (i.innerText || '').indexOf(kw) >= 0);
  const titleItem = byLabel('\u5546\u54c1\u540d\u79f0');           // 商品名称
  const descItem = byLabel('\u5546\u54c1\u63cf\u8ff0');           // 商品描述
  const priceItem = byLabel('\u552e\u4ef7');                       // 售价（元）
  const locItem = byLabel('\u4ea4\u6613\u5730\u70b9');             // 交易地点
  if (!titleItem || !descItem || !priceItem) {
    return JSON.stringify({ok: false, reason: 'form item missing'});
  }
  fill(titleItem.querySelector('input'), arguments_title);
  fill(descItem.querySelector('textarea'), arguments_desc);
  fill(priceItem.querySelector('input'), arguments_price);
  if (locItem && arguments_loc) {
    const loc = locItem.querySelector('input');
    if (loc) fill(loc, arguments_loc);
  }
  return JSON.stringify({ok: true});
})()
"""

# 分类：el-cascader —— 分四步同步执行（点开 / hover 一级 / 点二级 / 回读选中值），
# 不用 async IIFE：agent-browser 的 eval 不保证 await Promise，异步等待由 Python 侧 sleep 承担
JS_CASCADER_OPEN = r"""
(() => {
  const items = Array.from(document.querySelectorAll('.el-form-item'));
  const item = items.find(i => (i.innerText || '').indexOf('\u5546\u54c1\u5206\u7c7b') >= 0);
  if (!item) return JSON.stringify({ok: false, reason: 'no cascader item'});
  const input = item.querySelector('.el-cascader .el-input__inner') || item.querySelector('input');
  if (!input) return JSON.stringify({ok: false, reason: 'no cascader input'});
  input.click();
  return JSON.stringify({ok: true});
})()
"""

JS_CASCADER_HOVER_FIRST = r"""
(() => {
  const panel = document.querySelector('.el-cascader-panel');
  if (!panel) return JSON.stringify({ok: false, reason: 'no panel'});
  const first = panel.querySelector('.el-cascader-menu .el-cascader-node');
  if (!first) return JSON.stringify({ok: false, reason: 'no first node'});
  first.dispatchEvent(new MouseEvent('mouseenter', {bubbles: true}));
  return JSON.stringify({ok: true, label: first.innerText.trim()});
})()
"""

JS_CASCADER_CLICK_LEAF = r"""
(() => {
  const menus = document.querySelectorAll('.el-cascader-panel .el-cascader-menu');
  if (!menus.length) return JSON.stringify({ok: false, reason: 'no panel'});
  const leafMenu = menus.length > 1 ? menus[menus.length - 1] : menus[0];
  const leaf = leafMenu.querySelectorAll('.el-cascader-node')[0];
  if (!leaf) return JSON.stringify({ok: false, reason: 'no leaf node'});
  leaf.click();
  return JSON.stringify({ok: true, label: leaf.innerText.trim()});
})()
"""

JS_CASCADER_READ = r"""
(() => {
  const items = Array.from(document.querySelectorAll('.el-form-item'));
  const item = items.find(i => (i.innerText || '').indexOf('\u5546\u54c1\u5206\u7c7b') >= 0);
  const value = item ? ((item.querySelector('input') || {}).value || '') : '';
  return JSON.stringify({ok: value.trim().length > 0, value: value});
})()
"""

# 成色：el-select —— 两步（点开 / 按文本点选项）
JS_CONDITION_OPEN = r"""
(() => {
  const items = Array.from(document.querySelectorAll('.el-form-item'));
  const item = items.find(i => (i.innerText || '').indexOf('\u6210\u8272') >= 0);
  if (!item) return JSON.stringify({ok: false, reason: 'no condition item'});
  const input = item.querySelector('input');
  if (!input) return JSON.stringify({ok: false, reason: 'no select input'});
  input.click();
  return JSON.stringify({ok: true});
})()
"""

JS_CONDITION_PICK = r"""
(() => {
  const option = Array.from(document.querySelectorAll('.el-select-dropdown__item'))
      .find(e => e.offsetParent !== null && e.innerText.trim() === '\u51e0\u4e4e\u5168\u65b0');
  if (!option) return JSON.stringify({ok: false, reason: 'option not found'});
  option.click();
  return JSON.stringify({ok: true});
})()
"""

JS_PICK_TRADE = r"""
(() => {
  const items = Array.from(document.querySelectorAll('.el-form-item'));
  const item = items.find(i => (i.innerText || '').indexOf('\u4ea4\u6613\u65b9\u5f0f') >= 0);
  if (!item) return JSON.stringify({ok: false, reason: 'no trade item'});
  const radio = Array.from(item.querySelectorAll('.el-radio'))
      .find(e => (e.innerText || '').indexOf('\u6821\u5185\u9762\u4ea4') >= 0);
  if (!radio) return JSON.stringify({ok: false, reason: 'radio not found'});
  radio.click();
  return JSON.stringify({ok: true});
})()
"""

JS_SUBMIT = r"""
(() => {
  const btn = Array.from(document.querySelectorAll('button'))
      .find(b => (b.innerText || '').trim() === '\u63d0\u4ea4\u5ba1\u6838');
  if (!btn) return JSON.stringify({clicked: false});
  btn.click();
  return JSON.stringify({clicked: true});
})()
"""

JS_MY_PRODUCTS = r"""
JSON.stringify({
  url: location.href,
  msg: (document.querySelector('.el-message') || {}).innerText || '',
  tabs: Array.from(document.querySelectorAll('.el-tabs__item')).map(e => e.innerText.trim()),
  rows: Array.from(document.querySelectorAll('.el-table__body-wrapper tbody tr'))
      .map(r => r.innerText.replace(/\s+/g, ' ').trim())
})
"""

JS_CLICK_ROW_BUTTON = r"""
(() => {
  const rows = Array.from(document.querySelectorAll('.el-table__body-wrapper tbody tr'));
  const row = rows.find(r => r.innerText.indexOf(%s) >= 0);
  if (!row) return JSON.stringify({ok: false, reason: 'row not found'});
  const btn = Array.from(row.querySelectorAll('button'))
      .find(b => b.innerText.trim() === '\u5ba1\u6838\u8bb0\u5f55');
  if (!btn) return JSON.stringify({ok: false, reason: 'btn not found'});
  btn.click();
  return JSON.stringify({ok: true});
})()
"""

JS_AUDIT_DIALOG = r"""
JSON.stringify({
  url: location.href,
  title: (document.querySelector('.el-dialog__title') || {}).innerText || '',
  rows: Array.from(document.querySelectorAll('.el-dialog .el-table__body-wrapper tbody tr'))
      .map(r => r.innerText.replace(/\s+/g, ' ').trim()),
  empty: (document.querySelector('.el-dialog .el-empty__description') || {}).innerText || ''
})
"""

JS_CLOSE_DIALOG = r"""
(() => {
  const btn = document.querySelector('.el-dialog__headerbtn');
  if (!btn) return JSON.stringify({clicked: false});
  btn.click();
  return JSON.stringify({clicked: true});
})()
"""

JS_DETAIL = r"""
JSON.stringify({
  url: location.href,
  title: (document.querySelector('.title') || {}).innerText || '',
  emptyDesc: (document.querySelector('.el-empty__description') || {}).innerText || ''
})
"""


# ------------------------------------------------------------------ 发布流程

def publish_via_browser(args, title, description, label):
    """在发布页真实填表提交，返回 (message, landed_url)。"""
    open_url(f"{FE}/publish", wait=5)
    filled = js(JS_FILL_TEXT
                .replace("arguments_title", js_str(title))
                .replace("arguments_desc", js_str(description))
                .replace("arguments_price", js_str("150"))
                .replace("arguments_loc", js_str("东区图书馆门口")), f"fill_{label}")
    guard(filled, f"{label} 填表")
    record(filled.get("ok") is True, f"[{label}] 文本字段填写成功", filled)

    cat_open = js(JS_CASCADER_OPEN, f"cat_open_{label}")
    guard(cat_open, f"{label} 打开分类级联")
    record(cat_open.get("ok") is True, f"[{label}] 打开分类级联面板", cat_open)
    time.sleep(0.8)
    cat_hover = js(JS_CASCADER_HOVER_FIRST, f"cat_hover_{label}")
    guard(cat_hover, f"{label} hover 一级分类")
    record(cat_hover.get("ok") is True, f"[{label}] hover 展开二级分类", cat_hover)
    time.sleep(0.8)
    cat_click = js(JS_CASCADER_CLICK_LEAF, f"cat_leaf_{label}")
    guard(cat_click, f"{label} 点选二级分类")
    record(cat_click.get("ok") is True, f"[{label}] 选中二级分类", cat_click)
    time.sleep(0.6)
    cat = js(JS_CASCADER_READ, f"cat_read_{label}")
    guard(cat, f"{label} 回读分类值")
    record(cat.get("ok") is True, f"[{label}] el-cascader 选到分类", cat)

    cond_open = js(JS_CONDITION_OPEN, f"cond_open_{label}")
    guard(cond_open, f"{label} 打开成色下拉")
    record(cond_open.get("ok") is True, f"[{label}] 打开成色下拉", cond_open)
    time.sleep(0.8)
    cond = js(JS_CONDITION_PICK, f"cond_pick_{label}")
    guard(cond, f"{label} 选成色")
    record(cond.get("ok") is True, f"[{label}] el-select 选到「几乎全新」", cond)

    trade = js(JS_PICK_TRADE, f"trade_{label}")
    guard(trade, f"{label} 选交易方式")
    record(trade.get("ok") is True, f"[{label}] 选到「校内面交」", trade)

    sub = js(JS_SUBMIT, f"submit_{label}")
    guard(sub, f"{label} 提交")
    record(sub.get("clicked") is True, f"[{label}] 点击「提交审核」", sub)
    # toast（ElMessage）3s 自动关闭：先抢读提示，再等路由跳转完成
    time.sleep(1.2)
    early = js(JS_MY_PRODUCTS, f"toast_{label}")
    toast = (early or {}).get("msg") or ""
    v = read_page(JS_MY_PRODUCTS, f"after_{label}", f"{FE}/products/my")
    if not toast:
        toast = (v or {}).get("msg") or ""
    return v, toast


# ------------------------------------------------------------------ 主流程

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--seller", required=True)
    ap.add_argument("--buyer", required=True)
    ap.add_argument("--password", required=True)
    ap.add_argument("--tag", required=True)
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
    check_browser()

    clean_title = f"{args.tag} 九成新机械键盘"
    clean_desc = f"{args.tag} 干净的机械键盘，九成新，无拆修，当面交易"
    bad_title = f"{args.tag} 代写论文服务"
    bad_desc = f"{args.tag} 违禁词验证专用，正常的商品描述"

    # ---------------------------------------------------------------- ① 登录卖家
    print("\n---- ① 登录卖家 → 打开发布页 ----")
    open_url(f"{FE}/login", wait=5)
    lg = js(JS_LOGIN % (js_str(args.seller), js_str(args.password)), "01_login_seller")
    guard(lg, "① 登录卖家")
    record(lg.get("ok") is True, "卖家登录表单提交成功", lg)
    time.sleep(4)

    # ---------------------------------------------------------------- ② 发布干净商品
    print("\n---- ② 真实发布干净商品：提示「通过」→ 我的商品「在售」----")
    v1, msg1 = publish_via_browser(args, clean_title, clean_desc, "clean")
    record("/products/my" in (v1.get("url") or ""), "提交后跳转到我的商品", v1.get("url"))
    record("通过" in msg1, "提交提示用后端原文（含「通过」）", msg1)
    row1 = next((r for r in v1.get("rows") or [] if clean_title in r), None)
    record(row1 is not None, "我的商品列表出现刚发布的商品", clean_title)
    record(row1 is not None and "在售" in row1, "干净内容同步审核后直接「在售」", row1)
    shot("01_发布干净商品_在售.png", "干净内容：发布即通过、直接在售")

    # ---------------------------------------------------------------- ③ 审核记录（PASS）
    print("\n---- ③ 「审核记录」对话框：PASS 记录 ----")
    c1 = js(JS_CLICK_ROW_BUTTON % js_str(clean_title), "03_click_audit_clean")
    guard(c1, "③ 打开审核记录")
    record(c1.get("ok") is True, "行操作里有「审核记录」入口", c1)
    time.sleep(2)
    d1 = read_page(JS_AUDIT_DIALOG, "03_audit_dialog_clean", f"{FE}/products/my")
    text1 = " ".join(d1.get("rows") or [])
    record("通过" in text1 and "AI审核" in text1, "PASS 记录：结论「通过」+ 来源「AI审核」", text1[:200])
    record("rule-engine" in text1 or "风险" in text1, "记录带审核意见", text1[:200])
    shot("02_审核记录_PASS.png", "PASS 审核记录对话框")
    js(JS_CLOSE_DIALOG, "03_close_dialog")
    time.sleep(1)

    # ---------------------------------------------------------------- ④ 发布违禁词商品
    print("\n---- ④ 发布违禁词商品：提示「未通过」→「审核拒绝」+ 拒绝原因 ----")
    v2, msg2 = publish_via_browser(args, bad_title, bad_desc, "bad")
    record("/products/my" in (v2.get("url") or ""), "提交后跳转到我的商品", v2.get("url"))
    record("未通过" in msg2 or "拒绝" in msg2, "提交提示反映拒绝结论", msg2)
    row2 = next((r for r in v2.get("rows") or [] if bad_title in r), None)
    record(row2 is not None, "我的商品列表出现违禁词商品", bad_title)
    record(row2 is not None and "审核拒绝" in row2, "该商品状态为「审核拒绝」", row2)
    record(row2 is not None and "违禁词" in row2, "拒绝原因列直接展示给所有者", row2)
    shot("03_发布违禁词商品_审核拒绝.png", "违禁词：审核拒绝 + 拒绝原因")

    # ---------------------------------------------------------------- ⑤ 审核记录（REJECT）
    print("\n---- ⑤ 「审核记录」对话框：REJECT 记录 ----")
    c2 = js(JS_CLICK_ROW_BUTTON % js_str(bad_title), "05_click_audit_bad")
    guard(c2, "⑤ 打开审核记录")
    record(c2.get("ok") is True, "违禁词商品也有审核记录入口", c2)
    time.sleep(2)
    d2 = read_page(JS_AUDIT_DIALOG, "05_audit_dialog_bad", f"{FE}/products/my")
    text2 = " ".join(d2.get("rows") or [])
    record("拒绝" in text2 and "违禁词" in text2,
           "REJECT 记录：结论「拒绝，违规」+ 违禁词原因可解释", text2[:200])
    shot("04_审核记录_REJECT.png", "REJECT 审核记录对话框")
    js(JS_CLOSE_DIALOG, "05_close_dialog")
    time.sleep(1)

    # ---------------------------------------------------------------- ⑥ 买家视角
    print("\n---- ⑥ 买家视角：干净商品详情可见；违禁商品 403 ----")
    # 用接口定位两件商品的 id（公开列表只含干净商品；违禁的从卖家"我的商品"拿）
    seller_token = api_login(args.seller, args.password)
    buyer_token = api_login(args.buyer, args.password)
    kw = urllib.parse.quote(args.tag)
    public = api_get(f"/products?pageNum=1&pageSize=50&keyword={kw}")["data"]["records"]
    clean_id = next((int(p["id"]) for p in public if p["title"] == clean_title), None)
    mine = api_get("/products/my?pageNum=1&pageSize=50", seller_token)["data"]["records"]
    bad_id = next((int(p["id"]) for p in mine if p["title"] == bad_title), None)
    record(clean_id is not None, "公开列表能搜到干净商品（接口核对）", str(clean_id))
    record(all(int(p["id"]) != bad_id for p in public if bad_id),
           "公开列表搜不到违禁商品（接口核对）", str(bad_id))

    open_url(f"{FE}/", wait=4)
    cl = js("localStorage.clear(); sessionStorage.clear(); JSON.stringify({cleared: true})", "06_clear")
    guard(cl, "⑥ 清登录态")
    open_url(f"{FE}/login", wait=5)
    lg2 = js(JS_LOGIN % (js_str(args.buyer), js_str(args.password)), "06_login_buyer")
    guard(lg2, "⑥ 登录买家")
    record(lg2.get("ok") is True, "买家登录成功", lg2)
    time.sleep(4)

    open_url(f"{FE}/products/{clean_id}", wait=6)
    b1 = read_page(JS_DETAIL, "06_buyer_clean_detail", f"{FE}/products/{clean_id}")
    record(clean_title in (b1.get("title") or ""), "买家能打开审核通过的商品详情", b1.get("title"))
    shot("05_买家_干净商品详情可见.png", "买家视角：审核通过的商品公开可见")

    open_url(f"{FE}/products/{bad_id}", wait=6)
    b2 = read_page(JS_DETAIL, "06_buyer_bad_detail", f"{FE}/products/{bad_id}")
    record("只有卖家本人与管理员可以查看" in (b2.get("emptyDesc") or ""),
           "买家访问被拒商品：403 文案，审核把住了公开的门", b2.get("emptyDesc"))
    record(not b2.get("title"), "商品信息零泄漏（没有标题）", b2.get("title"))
    shot("06_买家_违禁商品403.png", "买家视角：被拒商品 403")


if __name__ == "__main__":
    sys.exit(main())
