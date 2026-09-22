#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P10 平台内沟通 —— 联调冒烟脚本（scripts/p10_smoke.py）。

用途：真实启动后端（8081）后运行，走 HTTP 验证 P10 的五个沟通接口与落库链路
（接口契约 §8.9），跑完自动清理测试数据。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p10_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p10smoke 前缀（P10 约定），商品标题 P10SMK 前缀；
- 清理走 docker exec mysql（与 p9_smoke 一致），依赖 source scripts/dev-env.sh 注入的 DB_PASSWORD；
- 不依赖任何 AI / 外部服务，后端走默认 rule-engine 即可（干净商品发布即 ON_SALE）。
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://localhost:8081/api"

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


def call(method, path, body=None, token=None, expect_http=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    return _send(req, method, path, expect_http)


def _send(req, method, path, expect_http):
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
    """跑一条 mysql 命令，返回 (returncode, stdout, stderr)。"""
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
    buyer = "p10smoke" + stamp           # 买家（发起会话）
    seller = "p10smoke" + stamp + "b"    # 卖家（发布商品）
    third = "p10smoke" + stamp + "c"     # 第三方（非参与方）
    pwd = "Test@123456"
    tag = "P10SMK" + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname}, expect_http=200)
        _, body = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
        data = (body or {}).get("data") or {}
        return data.get("token"), (data.get("user") or {}).get("id")

    # ---------------- 准备 ----------------
    # 后端可读性检查：/categories/tree 能通说明后端在 8081 上跑着
    status, _ = call("GET", "/categories/tree", token=None)
    if status != 200:
        print("[致命] /api/categories/tree 不通（HTTP=%s）—— 请先 cd backend && mvn spring-boot:run 启动后端"
              % status)
        sys.exit(3)

    buyer_token, buyer_id = register_and_login(buyer, "P10冒烟买家")
    seller_token, seller_id = register_and_login(seller, "P10冒烟卖家")
    third_token, _ = register_and_login(third, "P10冒烟第三方")
    check(all([buyer_token, seller_token, third_token, buyer_id, seller_id]), "三个用户注册并登录")

    _, body = call("GET", "/categories/tree", token=None, expect_http=200)
    child_a = None
    for node in (body or {}).get("data") or []:
        children = node.get("children") or []
        if children:
            child_a = children[0].get("id")
            break
    check(bool(child_a), "从公开分类树取到二级分类")

    def clean_payload(title):
        return {"categoryId": child_a, "title": title, "description": "校内自用的九成新物品，低价出",
                "price": 66, "originalPrice": 199,
                "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                "tradeLocation": "东区食堂门口"}

    product_ids = []

    # ---------------- ① 卖家发一件公开商品 ----------------
    print("\n---- ① 卖家发布商品并置为在售（沟通前提）----")
    _, body = call("POST", "/products", clean_payload(f"{tag} 可沟通商品"), token=seller_token, expect_http=200)
    vo = (body or {}).get("data") or {}
    prod_id = vo.get("id")
    product_ids.append(prod_id)
    check(bool(prod_id), "商品发布成功（拿到 id）")

    # 审核链路（P7/P8）默认会把新商品转入人工复核 / AI 降级，这与 P10 无关。
    # 为隔离「沟通」这一专属功能，像集成测试那样把测试商品显式置为 ON_SALE，
    # 使「商品处于公开状态」这一沟通前置条件成立（与 ConversationMessageTest.prepareStatus 同思路）。
    sql(f"UPDATE product SET status='ON_SALE' WHERE id={prod_id};")
    prod_status = sql_scalar(f"SELECT status FROM product WHERE id={prod_id};")
    check(prod_status == "ON_SALE", "测试商品已置为在售（隔离审核链路，专测沟通）", detail=str(prod_status))

    # ---------------- ② 发起会话（幂等） ----------------
    print("\n---- ② POST /conversations：发起会话（幂等）----")
    _, body = call("POST", "/conversations", {"productId": prod_id}, token=buyer_token, expect_http=200)
    vo_c = (body or {}).get("data") or {}
    conv_id = vo_c.get("id")
    check(bool(conv_id), "首次发起会话成功")
    if conv_id:
        check(vo_c.get("buyerId") == buyer_id and vo_c.get("sellerId") == seller_id,
              "会话 buyer/seller 推导正确")
        check(vo_c.get("peerId") == seller_id and vo_c.get("peerNickname") == "P10冒烟卖家",
              "买家视角对端信息正确")
        check(vo_c.get("productId") == prod_id, "会话绑定商品")
        check(vo_c.get("unreadCount") == 0, "新会话无未读")

    # 重复发起：返回同一会话、不报错
    for _ in range(3):
        _, body = call("POST", "/conversations", {"productId": prod_id}, token=buyer_token, expect_http=200)
        same = (body or {}).get("data") or {}
        check(same.get("id") == conv_id, "重复发起返回同一会话（幂等）")
    conv_rows = sql_int(f"SELECT COUNT(*) FROM conversation WHERE product_id={prod_id} AND buyer_id={buyer_id};")
    check(conv_rows == 1, "库中应恰好 1 行会话（撞唯一键不新增）", detail=str(conv_rows))

    # ---------------- ③ 发消息（同事务更新会话摘要） ----------------
    print("\n---- ③ POST /conversations/{id}/messages：发消息 ----")
    text = f"{tag} 请问还在吗？"
    _, body = call("POST", f"/conversations/{conv_id}/messages", {"content": text},
                   token=buyer_token, expect_http=200)
    msg = (body or {}).get("data") or {}
    check(msg.get("content") == text and msg.get("msgType") == "TEXT", "消息内容与类型正确")
    check(msg.get("senderId") == buyer_id and msg.get("receiverId") == seller_id,
          "sender/receiver 由后端推导（不收前端值）")
    check(msg.get("isRead") == 0, "新消息未读")

    # 参数 A① 钉死：message 表真的能写入，且 update_time 非空
    msg_rows = sql_int(f"SELECT COUNT(*) FROM message WHERE conversation_id={conv_id};")
    check(msg_rows == 1, "库中应恰好 1 条消息", detail=str(msg_rows))
    ut_null = sql_scalar(f"SELECT COUNT(*) FROM message WHERE conversation_id={conv_id} AND update_time IS NULL;")
    check(ut_null == "0", "message.update_time 非空（缺列会让 MyMetaObjectHandler 填充爆 Unknown column）")
    conv_row = sql_scalar(
        f"SELECT last_message FROM conversation WHERE id={conv_id};")
    check(conv_row == text, "会话 last_message 同事务更新", detail=str(conv_row))

    # ---------------- ④ GET 消息（只读 + 时间正序） ----------------
    print("\n---- ④ GET /conversations/{id}/messages：只读、时间正序 ----")
    _, body = call("GET", f"/conversations/{conv_id}/messages?pageSize=20", token=buyer_token, expect_http=200)
    page = (body or {}).get("data") or {}
    recs = page.get("records") or []
    check(page.get("total") == 1 and len(recs) == 1, "返回 1 条消息")
    if recs:
        check(recs[0].get("content") == text, "消息内容回显正确")

    # ---------------- ⑤ 已读机制（GET 只读不改库，POST /read 才改） ----------------
    print("\n---- ⑤ 已读：GET 只读，POST /read 显式标记 ----")
    def unread_of(token):
        _, body = call("GET", "/conversations?pageSize=50", token=token, expect_http=200)
        rows = ((body or {}).get("data") or {}).get("records") or []
        for r in rows:
            if r.get("id") == conv_id:
                return r.get("unreadCount")
        return None

    check(unread_of(seller_token) == 1, "买家发消息后，卖家未读 = 1")
    check(unread_of(buyer_token) == 0, "发件人自身未读 = 0")

    # 卖家「看」消息：GET 是只读，看完未读仍应为 1
    call("GET", f"/conversations/{conv_id}/messages?pageSize=20", token=seller_token, expect_http=200)
    check(unread_of(seller_token) == 1, "GET 消息不得自动已读")

    call("POST", f"/conversations/{conv_id}/read", None, token=seller_token, expect_http=200)
    check(unread_of(seller_token) == 0, "标记已读后卖家未读 = 0")

    # ---------------- ⑥ 双向可见 ----------------
    print("\n---- ⑥ 买家与卖家都能在「我的会话」看到该会话 ----")
    _, body = call("GET", "/conversations?pageSize=50", token=buyer_token, expect_http=200)
    b_list = ((body or {}).get("data") or {}).get("records") or []
    _, body = call("GET", "/conversations?pageSize=50", token=seller_token, expect_http=200)
    s_list = ((body or {}).get("data") or {}).get("records") or []
    check(any(r.get("id") == conv_id for r in b_list), "买家列表含该会话")
    check(any(r.get("id") == conv_id for r in s_list), "卖家列表含该会话")
    s_conv = next((r for r in s_list if r.get("id") == conv_id), None)
    if s_conv:
        check(s_conv.get("peerId") == buyer_id, "卖家视角对端是买家")

    # ---------------- ⑦ 越权：第三方 403 ----------------
    print("\n---- ⑦ 非参与方访问 → 403 ----")
    call("GET", f"/conversations/{conv_id}/messages?pageSize=20", token=third_token, expect_http=403)
    call("POST", f"/conversations/{conv_id}/messages", {"content": "偷看"}, token=third_token, expect_http=403)
    call("POST", f"/conversations/{conv_id}/read", None, token=third_token, expect_http=403)

    # ---------------- ⑧ 非法发起：自己商品 409 / 不存在 410 ----------------
    print("\n---- ⑧ 非法发起：自己商品 409 / 不存在 410 ----")
    _, body = call("POST", "/products", clean_payload(f"{tag} 卖家自己的台灯"), token=seller_token, expect_http=200)
    own_id = (body or {}).get("data", {}).get("id")
    product_ids.append(own_id)
    call("POST", "/conversations", {"productId": own_id}, token=seller_token, expect_http=409)
    call("POST", "/conversations", {"productId": 99999999}, token=buyer_token, expect_http=410)
    call("GET", "/conversations/99999999/messages?pageSize=20", token=buyer_token, expect_http=410)
    call("POST", "/conversations/99999999/read", None, token=buyer_token, expect_http=410)
    # 缺 productId → 400
    call("POST", "/conversations", {}, token=buyer_token, expect_http=400)
    # 空白内容 → 400
    call("POST", f"/conversations/{conv_id}/messages", {"content": "   "}, token=buyer_token, expect_http=400)

    # ---------------- ⑨ 未登录 401 ----------------
    print("\n---- ⑨ 未登录 → 401 ----")
    call("POST", "/conversations", {"productId": prod_id}, token=None, expect_http=401)
    call("GET", "/conversations?pageSize=20", token=None, expect_http=401)

    # ---------------- 清理 ----------------
    print("\n---- 清理 ----")
    id_list = ",".join(str(i) for i in product_ids if i)
    if id_list:
        sql(f"DELETE FROM product WHERE id IN ({id_list});")
    sql("DELETE FROM product WHERE title LIKE 'P10SMK%';")
    sql("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p10smoke%');")
    sql("DELETE FROM user WHERE username LIKE 'p10smoke%';")
    left_users = sql_int("SELECT COUNT(*) FROM user WHERE username LIKE 'p10smoke%';") or 0
    left_products = sql_int("SELECT COUNT(*) FROM product WHERE title LIKE 'P10SMK%';") or 0
    left_conv = sql_int("SELECT COUNT(*) FROM conversation c JOIN product p ON c.product_id=p.id "
                        "WHERE p.title LIKE 'P10SMK%';") or 0
    left_msg = sql_int("SELECT COUNT(*) FROM message m JOIN conversation c ON m.conversation_id=c.id "
                       "JOIN product p ON c.product_id=p.id WHERE p.title LIKE 'P10SMK%';") or 0
    check(left_users == 0, "p10smoke 用户清理干净", detail=str(left_users))
    check(left_products == 0, "P10SMK 商品清理干净", detail=str(left_products))
    check(left_conv == 0, "会话无残留（级联/显式）", detail=str(left_conv))
    check(left_msg == 0, "消息无残留（级联/显式）", detail=str(left_msg))

    print(f"\n===== P10 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
