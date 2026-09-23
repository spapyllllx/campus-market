#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P13 交易评价 —— 联调冒烟脚本（scripts/p13_smoke.py）。

走 HTTP 验证 P13 的评价接口（接口契约 §8.11）：创建评价（正常互评）、防未完成 409、
防重复 409、防伪造 403、未登录 401、交易不存在 410、rating/content 越界 400、我的评价列表
（role=written/received）+ 回库断言。跑完自动清理（顺序：review → trade → message/conversation → product → user）。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端（必须是含 P13 的代码）
    python scripts/p13_smoke.py

指纹自检：带令牌访问 GET /api/reviews，若 404 说明 8081 上跑的是 P12 之前的旧代码（没有
/reviews 处理器），必须重启后端后重跑。⚠️ 不能用"未登录 401"判活：鉴权发生在 HandlerMapping 之前。
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8081/api"

# 禁用一切代理（本机 http_proxy 会把 localhost 也代理掉）
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

passed = 0
failed = 0


def check(cond, label, detail=None):
    global passed, failed
    if cond:
        passed += 1
        print(f"[PASS] {label}")
    else:
        failed += 1
        print(f"[FAIL] {label}" + (f"  —— {detail}" if detail else ""))


def call(method, path, body=None, token=None, expect_http=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=20) as resp:
            status = resp.status
            raw = resp.read()
    except urllib.error.HTTPError as e:
        status = e.code
        raw = e.read()
    text = raw.decode("utf-8", errors="replace")
    try:
        parsed = json.loads(text)
    except json.JSONDecodeError:
        parsed = None
    shown = path if len(path) <= 110 else path[:107] + "..."
    if expect_http is not None:
        check(status == expect_http,
              f"{method} {shown} HTTP={status}（预期 {expect_http}）",
              detail=None if parsed is None else parsed.get("message"))
    return status, parsed


def _mysql_run(args):
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "--default-character-set=utf8mb4",
         "campus_market"] + args,
        capture_output=True)
    return result.returncode, (result.stdout or b"").decode("utf-8", errors="replace"), \
        (result.stderr or b"").decode("utf-8", errors="replace")


def sql_scalar(statement):
    code, out, err = _mysql_run(["-N", "-e", statement])
    if code != 0:
        print(f"[警告] SQL 查询失败：{err.strip()}")
        return None
    lines = out.strip().splitlines()
    return lines[0] if lines else None


def sql(statement):
    sql_scalar(statement)


def sql_int(statement):
    value = sql_scalar(statement)
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：DB_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    buyer = "p13smoke" + stamp
    seller = "p13smoke" + stamp + "b"
    third = "p13smoke" + stamp + "c"
    pwd = "Test@123456"
    tag = "P13SMK" + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname}, expect_http=200)
        _, body = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
        data = (body or {}).get("data") or {}
        return data.get("token"), (data.get("user") or {}).get("id")

    status, _ = call("GET", "/categories/tree", token=None)
    if status != 200:
        print("[致命] /api/categories/tree 不通（HTTP=%s）—— 请先 cd backend && mvn spring-boot:run 启动后端"
              % status)
        sys.exit(3)

    buyer_token, buyer_id = register_and_login(buyer, "P13冒烟买家")
    seller_token, seller_id = register_and_login(seller, "P13冒烟卖家")
    third_token, _ = register_and_login(third, "P13冒烟第三方")
    check(all([buyer_token, seller_token, third_token, buyer_id, seller_id]), "三个用户注册并登录")

    # P13 指纹：带令牌访问 GET /api/reviews，旧代码（无 /reviews 处理器）→ 404
    probe_status, _ = call("GET", "/reviews?pageSize=1", token=buyer_token)
    if probe_status == 404:
        print("[致命] 带令牌访问 GET /api/reviews 返回 404 —— 8081 上跑的是 P13 之前的旧代码。"
              "请重启后端（cd backend && mvn spring-boot:run）后重跑本脚本。")
        sql("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%');")
        sql("DELETE FROM user WHERE username LIKE 'p13smoke%';")
        sys.exit(3)

    _, body = call("GET", "/categories/tree", token=None, expect_http=200)
    child_a = None
    for node in (body or {}).get("data") or []:
        children = node.get("children") or []
        if children:
            child_a = children[0].get("id")
            break
    check(bool(child_a), "从公开分类树取到二级分类")

    def clean_payload(title, price=66):
        return {"categoryId": child_a, "title": title, "description": "校内自用的九成新物品，低价出",
                "price": price, "originalPrice": 199,
                "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                "tradeLocation": "东区食堂门口"}

    def publish_on_sale(title, price=66):
        _, b = call("POST", "/products", clean_payload(title, price), token=seller_token, expect_http=200)
        pid = (b or {}).get("data", {}).get("id")
        sql(f"UPDATE product SET status='ON_SALE' WHERE id={pid};")
        return pid

    def start_conv(pid, token):
        _, b = call("POST", "/conversations", {"productId": pid}, token=token, expect_http=200)
        return (b or {}).get("data", {}).get("id")

    p_main = publish_on_sale(f"{tag} 评价用显示器", 150)
    conv = start_conv(p_main, buyer_token)
    _, body = call("POST", "/trades", {"conversationId": conv, "productId": p_main, "remark": tag + " 周末面交"},
                   token=buyer_token, expect_http=200)
    main_trade_id = (body or {}).get("data", {}).get("id")
    check(bool(main_trade_id), "发起交易成功")
    # 推到 COMPLETED
    call("POST", f"/trades/{main_trade_id}/accept", None, token=seller_token, expect_http=200)
    call("POST", f"/trades/{main_trade_id}/start", None, token=seller_token, expect_http=200)
    call("POST", f"/trades/{main_trade_id}/complete", None, token=buyer_token, expect_http=200)
    check(sql_scalar(f"SELECT status FROM trade WHERE id={main_trade_id};") == "COMPLETED", "主测交易已 COMPLETED")

    # 进行中交易（用于断言未完成不得评价 / canReview=false）
    p_prog = publish_on_sale(f"{tag} 评价用键盘", 88)
    conv_p = start_conv(p_prog, buyer_token)
    _, body = call("POST", "/trades", {"conversationId": conv_p, "productId": p_prog}, token=buyer_token, expect_http=200)
    prog_trade_id = (body or {}).get("data", {}).get("id")
    call("POST", f"/trades/{prog_trade_id}/accept", None, token=seller_token, expect_http=200)
    call("POST", f"/trades/{prog_trade_id}/start", None, token=seller_token, expect_http=200)

    # ---------------- ① 正常互评 ----------------
    print("\n---- ① 正常互评（reviewee 由后端推导）----")
    _, body = call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 5, "content": tag + " 东西很好"},
                   token=buyer_token, expect_http=200)
    vo = (body or {}).get("data") or {}
    check(vo.get("reviewerId") == buyer_id, "评价人 = 当前用户（后端推导）")
    check(vo.get("revieweeId") == seller_id, "被评价人 = 交易对端 seller（忽略前端任何传值）")
    check(vo.get("role") == "written", "买家视角 role=written")
    check(sql_int(f"SELECT COUNT(*) FROM review WHERE trade_id={main_trade_id};") == 1, "买家评价落库 1 行")

    _, body = call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 4},
                   token=seller_token, expect_http=200)
    check((body or {}).get("data", {}).get("revieweeId") == buyer_id, "卖家评价的被评价人 = 买家（后端推导）")
    check(sql_int(f"SELECT COUNT(*) FROM review WHERE trade_id={main_trade_id};") == 2, "双方评价落库 2 行")

    # ---------------- ② 硬校验 ----------------
    print("\n---- ② 硬校验（403 / 409 / 410 / 400 / 401）----")
    call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 3}, token=buyer_token, expect_http=409)
    call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 3}, token=seller_token, expect_http=409)
    call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 5}, token=third_token, expect_http=403)
    call("POST", "/reviews", {"tradeId": prog_trade_id, "rating": 5}, token=buyer_token, expect_http=409)
    call("POST", "/reviews", {"tradeId": 99999999, "rating": 5}, token=buyer_token, expect_http=410)
    call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 0}, token=buyer_token, expect_http=400)
    call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 6}, token=buyer_token, expect_http=400)
    call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 3, "content": "x" * 501},
         token=buyer_token, expect_http=400)
    call("POST", "/reviews", {"rating": 5}, token=buyer_token, expect_http=400)
    call("POST", "/reviews", {"tradeId": main_trade_id, "rating": 5}, token=None, expect_http=401)
    check(sql_int(f"SELECT COUNT(*) FROM review WHERE trade_id={main_trade_id};") == 2,
          "所有越界/越权调用均未产生额外评价行")

    # ---------------- ③ 我的评价列表 ----------------
    print("\n---- ③ GET /reviews 我的评价列表（role 维度）----")
    def records(token, extra=""):
        _, b = call("GET", f"/reviews?pageSize=100{extra}", token=token, expect_http=200)
        return ((b or {}).get("data") or {}).get("records") or []

    written = records(buyer_token, "&role=written")
    check(len(written) == 1 and written[0].get("role") == "written", "买家我发表的 = 1 条（5★）")
    received = records(buyer_token, "&role=received")
    check(len(received) == 1 and received[0].get("revieweeId") == buyer_id, "买家我收到的 = 1 条（卖家 4★）")
    check(all(r.get("role") == "written" for r in records(seller_token, "&role=written")),
          "role=written 全部是我发表的")
    call("GET", "/reviews?role=whatever", token=buyer_token, expect_http=400)
    call("GET", "/reviews", token=None, expect_http=401)

    # ---------------- 清理 ----------------
    print("\n---- 清理 ----")
    sql(f"DELETE FROM review WHERE trade_id IN (SELECT id FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%') OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%'));")
    sql("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%') "
        "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%');")
    sql("DELETE FROM message WHERE conversation_id IN "
        "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%') "
        "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%'));")
    sql("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%') "
        "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%');")
    sql("DELETE FROM product WHERE title LIKE 'P13SMK%';")
    sql("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p13smoke%');")
    sql("DELETE FROM user WHERE username LIKE 'p13smoke%';")

    left_users = sql_int("SELECT COUNT(*) FROM user WHERE username LIKE 'p13smoke%';") or 0
    left_prod = sql_int("SELECT COUNT(*) FROM product WHERE title LIKE 'P13SMK%';") or 0
    left_trade = sql_int("SELECT COUNT(*) FROM trade t JOIN product p ON t.product_id=p.id "
                         "WHERE p.title LIKE 'P13SMK%';") or 0
    left_review = sql_int("SELECT COUNT(*) FROM review r JOIN trade t ON r.trade_id=t.id "
                          "JOIN product p ON t.product_id=p.id WHERE p.title LIKE 'P13SMK%';") or 0
    check(left_users == 0, "p13smoke 用户清理干净", detail=str(left_users))
    check(left_prod == 0, "P13SMK 商品清理干净", detail=str(left_prod))
    check(left_trade == 0, "交易无残留", detail=str(left_trade))
    check(left_review == 0, "评价无残留", detail=str(left_review))

    print(f"\n===== P13 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
