#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P11 迭代十一（确认即占用 / 可见性收窄）—— 多买家端到端验收脚本。

用途：面向**真实运行的后端（8081）**走一遍任务书点名的完整剧本，
把"谁在什么阶段能看到这件商品"这件事从五个视角一次性钉死：

    卖家 S / 买家 A（发起且被确认）/ 买家 B（另一个买家，只沟通未成交）
    / 路人 C（登录但无关）/ 游客 / 管理员

剧本：
    ① 卖家发布 → 公开：所有人（含游客）详情 200，公开列表含该商品；
    ② 多买家沟通：A、B 各自与卖家建立会话并互发消息（PENDING 阶段商品公开才允许）；
    ③ A 发起交易 → PENDING：商品**保持公开**（游客/B/C 详情 200、列表仍含），
       B 再发起 → 409（同一商品只允许一笔进行中交易）；
    ④ 卖家 accept A → TRADING（确认即占用）：
       A / S / 管理员 详情 200；B / C / 游客 **404**（隐私 by 404，不暴露存在性）；
       公开列表**不再含**该商品；B 发起仍 409；
    ⑤ 卖家取消（TRADING → CANCELLED）→ 商品回退 ON_SALE：
       B / C / 游客 详情恢复 200，公开列表**重新含**该商品；
    ⑥ 清理，并断言无残留。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    python scripts/p11_visibility_e2e.py
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8081/api"
PREFIX = "p11e2e"
TITLE_TAG = "P11E2E"

# 禁用一切代理（本机 http_proxy 会把 localhost 也代理掉）
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

passed = 0
failed = 0


def check(cond, label, detail=None):
    global passed, failed
    mark = "PASS" if cond else "FAIL"
    if cond:
        passed += 1
    else:
        failed += 1
    print(f"[{mark}] {label}" + (f"  —— {detail}" if detail and not cond else ""))


def call(method, path, body=None, token=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=20) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw)
        except json.JSONDecodeError:
            return e.code, {"raw": raw}


def _mysql_run(statement):
    return subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}",
         "--default-character-set=utf8mb4", "campus_market", "-N", "-e", statement],
        capture_output=True)


def sql(statement):
    sql_scalar(statement)


def sql_scalar(statement):
    r = _mysql_run(statement)
    if r.returncode != 0:
        print(f"[警告] SQL 失败：{(r.stderr or b'').decode('utf-8', 'replace').strip()}")
        return None
    lines = (r.stdout or b"").decode("utf-8", "replace").strip().splitlines()
    return lines[0] if lines else None


def sql_int(statement):
    try:
        return int(sql_scalar(statement))
    except (TypeError, ValueError):
        return None


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：DB_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)
    admin_user = os.environ.get("CAMPUS_ADMIN_USERNAME", "admin")
    admin_pwd = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_pwd:
        print("错误：CAMPUS_ADMIN_PASSWORD 未设置（应在 docker/.env 中）")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    pwd = "Test@123456"
    tag = TITLE_TAG + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname})
        st, body = call("POST", "/auth/login", {"username": username, "password": pwd})
        data = (body or {}).get("data") or {}
        return data.get("token"), (data.get("user") or {}).get("id")

    # ---------------- 准备 ----------------
    st, _ = call("GET", "/categories/tree")
    if st != 200:
        print(f"[致命] /api/categories/tree 不通（HTTP={st}）—— 后端没起？")
        sys.exit(3)

    s_tok, s_id = register_and_login(PREFIX + stamp, "E2E卖家")
    a_tok, a_id = register_and_login(PREFIX + stamp + "a", "E2E买家A")
    b_tok, b_id = register_and_login(PREFIX + stamp + "b", "E2E买家B")
    c_tok, c_id = register_and_login(PREFIX + stamp + "c", "E2E路人C")
    check(all([s_tok, a_tok, b_tok, c_tok]), "卖家/买家A/买家B/路人C 注册并登录")

    st, body = call("POST", "/auth/login", {"username": admin_user, "password": admin_pwd})
    admin_tok = ((body or {}).get("data") or {}).get("token") if st == 200 else None
    if st != 200:
        print(f"[致命] 管理员 {admin_user} 登录失败：HTTP {st} {body}")
        sys.exit(3)
    check(bool(admin_tok), f"管理员 {admin_user} 登录（可见性豁免需要管理员视角）")

    _, body = call("GET", "/categories/tree")
    child_a = None
    for node in (body or {}).get("data") or []:
        children = node.get("children") or []
        if children:
            child_a = children[0].get("id")
            break
    check(bool(child_a), "取到二级分类")

    # 指纹：确认 8081 上是含「模拟支付 + 确认即占用」的本轮代码（旧代码没有 /pay）
    st, _ = call("GET", "/trades?pageSize=1", token=a_tok)
    if st == 404:
        print("[致命] 带令牌 GET /api/trades 返回 404 —— 8081 跑的是旧代码，请重启后端。")
        sys.exit(3)

    def listed(keyword, token=None, category=None):
        """公开列表里是否有该关键字的商品（分页取 100 条，够用）。"""
        q = f"/products?pageSize=100&keyword={keyword}"
        if category:
            q += f"&categoryId={category}"
        st, body = call("GET", q, token=token)
        if st != 200:
            return None
        recs = ((body or {}).get("data") or {}).get("records") or []
        return [r.get("id") for r in recs]

    def detail_status(pid, token=None):
        st, _ = call("GET", f"/products/{pid}", token=token)
        return st

    try:
        # 卖家发布（审核链路与本次验收无关，直接置 ON_SALE 隔离）
        st, body = call("POST", "/products", {
            "categoryId": child_a, "title": f"{tag} 机械键盘", "description": "九成新，宿舍自用，无划痕",
            "price": 288, "originalPrice": 599, "conditionLevel": "LIKE_NEW",
            "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}, token=s_tok)
        pid = ((body or {}).get("data") or {}).get("id")
        check(st == 200 and bool(pid), "卖家发布商品", detail=f"HTTP {st} {body}")
        sql(f"UPDATE product SET status='ON_SALE' WHERE id={pid};")

        # ---------------- ① 公开基线 ----------------
        print("\n---- ① 发布后在售：六个视角都应可见 ----")
        check(detail_status(pid) == 200, "游客详情 200")
        for name, tok in (("买家A", a_tok), ("买家B", b_tok), ("路人C", c_tok),
                          ("卖家", s_tok), ("管理员", admin_tok)):
            check(detail_status(pid, tok) == 200, f"{name}详情 200")
        ids = listed(tag)
        check(ids is not None and pid in ids, "公开列表含该商品（游客，不带令牌）", detail=str(ids))

        # ---------------- ② 多买家沟通 ----------------
        print("\n---- ② 多买家并行沟通（PENDING 前的正常行为）----")
        def start_conv(tok):
            st, b = call("POST", "/conversations", {"productId": pid}, token=tok)
            return st, ((b or {}).get("data") or {}).get("id")

        st_a, conv_a = start_conv(a_tok)
        st_b, conv_b = start_conv(b_tok)
        check(st_a == 200 and bool(conv_a), "买家A建立会话")
        check(st_b == 200 and bool(conv_b) and conv_b != conv_a, "买家B建立独立会话（多买家互不影响）")
        st, _ = call("POST", f"/conversations/{conv_a}/messages", {"content": "A：键盘还在吗？"}, token=a_tok)
        check(st == 200, "买家A发送消息")
        st, _ = call("POST", f"/conversations/{conv_b}/messages", {"content": "B：能便宜点吗？"}, token=b_tok)
        check(st == 200, "买家B发送消息（两笔会话并行）")

        # ---------------- ③ A 发起：PENDING 仍公开 ----------------
        print("\n---- ③ A 发起交易 → PENDING，商品必须**仍然公开** ----")
        st, body = call("POST", "/trades", {"conversationId": conv_a, "productId": pid,
                                            "remark": "周六上午面交"}, token=a_tok)
        trade_a = ((body or {}).get("data") or {}).get("id")
        check(st == 200 and bool(trade_a), "A 发起交易成功", detail=f"HTTP {st} {body}")
        check(sql_scalar(f"SELECT status FROM product WHERE id={pid};") == "ON_SALE",
              "发起未占用商品：库里仍是 ON_SALE（迭代十一推翻「发起即占用」）")
        check(detail_status(pid) == 200, "PENDING 阶段游客详情 200（未成交，不能藏）")
        check(detail_status(pid, b_tok) == 200, "PENDING 阶段买家B 详情 200（可继续比价）")
        check(detail_status(pid, c_tok) == 200, "PENDING 阶段路人C 详情 200")
        ids = listed(tag)
        check(ids is not None and pid in ids, "PENDING 阶段公开列表仍含该商品")

        st, body = call("POST", "/trades", {"conversationId": conv_b, "productId": pid}, token=b_tok)
        check(st == 409, "B 再发起 → 409（同一商品只允许一笔进行中交易）", detail=f"HTTP {st} {body}")
        check(sql_int(f"SELECT COUNT(*) FROM trade WHERE product_id={pid};") == 1, "库里仍只有 1 笔交易")

        # ---------------- ④ accept：确认即占用 + 可见性收窄 ----------------
        print("\n---- ④ 卖家 accept A → TRADING：仅属主/买家/管理员可见，其余 404 ----")
        st, body = call("POST", f"/trades/{trade_a}/accept", token=s_tok)
        check(st == 200, "卖家确认交易", detail=f"HTTP {st} {body}")
        check(sql_scalar(f"SELECT status FROM product WHERE id={pid};") == "TRADING",
              "确认同事务把商品置 TRADING（确认即占用）")

        check(detail_status(pid, a_tok) == 200, "买家A（成交方）详情 200")
        check(detail_status(pid, s_tok) == 200, "卖家（属主）详情 200")
        check(detail_status(pid, admin_tok) == 200, "管理员详情 200（运营可查）")
        st_b = detail_status(pid, b_tok)
        check(st_b == 404, "买家B 详情 404（隐私 by 404，不是 403）", detail=f"HTTP {st_b}")
        st_c = detail_status(pid, c_tok)
        check(st_c == 404, "路人C 详情 404", detail=f"HTTP {st_c}")
        st_g = detail_status(pid)
        check(st_g == 404, "游客详情 404", detail=f"HTTP {st_g}")

        ids = listed(tag)
        check(ids is not None and pid not in ids, "公开列表不再含该商品（游客）", detail=str(ids))
        ids = listed(tag, token=b_tok)
        check(ids is not None and pid not in ids, "公开列表对买家B 也不含（列表与详情同一口径）")
        st, _ = call("POST", "/trades", {"conversationId": conv_b, "productId": pid}, token=b_tok)
        check(st == 409, "TRADING 阶段 B 发起仍 409（不是 404，交易入口语义保持）")

        # 沟通侧信道：TRADING 商品不得再开新会话
        st, _ = call("POST", "/conversations", {"productId": pid}, token=c_tok)
        check(st in (403, 404, 409), "TRADING 阶段路人C 无法新开会话（沟通不能绕过可见性）",
              detail=f"HTTP {st}")

        # ---------------- ⑤ 取消 → 回退在售并重新公开 ----------------
        print("\n---- ⑤ 交易中取消 → 商品回退 ON_SALE 并重新公开 ----")
        st, body = call("POST", f"/trades/{trade_a}/cancel", {"reason": "临时不买了"}, token=s_tok)
        check(st == 200, "卖家取消交易", detail=f"HTTP {st} {body}")
        check(sql_scalar(f"SELECT status FROM trade WHERE id={trade_a};") == "CANCELLED", "交易 CANCELLED")
        check(sql_scalar(f"SELECT status FROM product WHERE id={pid};") == "ON_SALE",
              "商品回退 ON_SALE（TRADING → ON_SALE）")
        check(detail_status(pid, b_tok) == 200, "取消后买家B 详情恢复 200")
        check(detail_status(pid, c_tok) == 200, "取消后路人C 详情恢复 200")
        check(detail_status(pid) == 200, "取消后游客详情恢复 200")
        ids = listed(tag)
        check(ids is not None and pid in ids, "取消后公开列表重新含该商品")
        st, body = call("POST", "/trades", {"conversationId": conv_b, "productId": pid}, token=b_tok)
        check(st == 200, "取消后买家B 可以发起交易（流程不留死锁）", detail=f"HTTP {st} {body}")
    finally:
        # ---------------- ⑥ 清理 ----------------
        print("\n---- ⑥ 清理 ----")
        user_ids = f"(SELECT id FROM user WHERE username LIKE '{PREFIX}%')"
        sql(f"DELETE FROM trade WHERE buyer_id IN {user_ids} OR seller_id IN {user_ids};")
        sql(f"DELETE FROM message WHERE conversation_id IN "
            f"(SELECT id FROM conversation WHERE buyer_id IN {user_ids} OR seller_id IN {user_ids});")
        sql(f"DELETE FROM conversation WHERE buyer_id IN {user_ids} OR seller_id IN {user_ids};")
        sql(f"DELETE FROM product WHERE title LIKE '{TITLE_TAG}%';")
        sql(f"DELETE FROM user_credit WHERE user_id IN {user_ids};")
        sql(f"DELETE FROM user WHERE username LIKE '{PREFIX}%';")
        check(sql_int(f"SELECT COUNT(*) FROM user WHERE username LIKE '{PREFIX}%';") == 0, "用户清理干净")
        check(sql_int(f"SELECT COUNT(*) FROM product WHERE title LIKE '{TITLE_TAG}%';") == 0, "商品清理干净")
        check(sql_int("SELECT COUNT(*) FROM trade t JOIN product p ON t.product_id=p.id "
                      f"WHERE p.title LIKE '{TITLE_TAG}%';") == 0, "交易无残留")

    print(f"\n===== 可见性端到端验收：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
