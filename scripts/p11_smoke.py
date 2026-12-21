#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P11 交易申请与状态流转 —— 联调冒烟脚本（scripts/p11_smoke.py）。

用途：真实启动后端（8081）后运行，走 HTTP 验证 P11 的七个交易接口与落库链路
（接口契约 §8.10），跑完自动清理测试数据。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p11_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p11smoke 前缀（P11 约定），商品标题 P11SMK 前缀；
- 清理走 docker exec mysql（与 p10_smoke 一致），依赖 source scripts/dev-env.sh 注入的 DB_PASSWORD；
- 不依赖任何 AI / 外部服务，后端走默认 rule-engine 即可；商品状态用 SQL 显式置位以隔离审核链路；
- 覆盖 P11 启动指令 §八点名的验收：发起落 PENDING（商品保持公开，他人发起 409）、非在售 409、已有 active 409、
  非参与者 403、非法流转 409、accept→TRADING（商品同事务 TRADING，确认即占用）、complete→COMPLETED(商品 SOLD)、
  cancel→CANCELLED（含交易中取消后商品回到 ON_SALE）、会话前置校验、TRADING 商品路人/游客详情 404。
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
    buyer = "p11smoke" + stamp
    seller = "p11smoke" + stamp + "b"
    third = "p11smoke" + stamp + "c"
    pwd = "Test@123456"
    tag = "P11SMK" + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname}, expect_http=200)
        _, body = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
        data = (body or {}).get("data") or {}
        return data.get("token"), (data.get("user") or {}).get("id")

    # ---------------- 准备 ----------------
    status, _ = call("GET", "/categories/tree", token=None)
    if status != 200:
        print("[致命] /api/categories/tree 不通（HTTP=%s）—— 请先 cd backend && mvn spring-boot:run 启动后端"
              % status)
        sys.exit(3)

    buyer_token, buyer_id = register_and_login(buyer, "P11冒烟买家")
    seller_token, seller_id = register_and_login(seller, "P11冒烟卖家")
    third_token, _ = register_and_login(third, "P11冒烟第三方")
    check(all([buyer_token, seller_token, third_token, buyer_id, seller_id]), "三个用户注册并登录")

    # P11 指纹：确认 8081 上跑的是**含交易接口的本阶段代码**，而不是上一场会话残留的旧进程。
    # 注意不能用"未登录访问 /trades 得 401"来判定 —— 旧代码同样会被 Security 拦成 401
    # （鉴权发生在 HandlerMapping 之前）。必须带令牌问：旧代码没有 /trades 处理器 → 404。
    probe_status, _ = call("GET", "/trades?pageSize=1", token=buyer_token)
    if probe_status == 404:
        print("[致命] 带令牌访问 GET /api/trades 返回 404 —— 8081 上跑的是 P11 之前的旧代码。"
              "请重启后端（cd backend && mvn spring-boot:run）后重跑本脚本。")
        sql("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%');")
        sql("DELETE FROM user WHERE username LIKE 'p11smoke%';")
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
        # 隔离审核链路（P7/P8 默认会把新商品转入人工复核），显式置为在售专测交易
        sql(f"UPDATE product SET status='ON_SALE' WHERE id={pid};")
        return pid

    def start_conv(pid, token):
        _, b = call("POST", "/conversations", {"productId": pid}, token=token, expect_http=200)
        return (b or {}).get("data", {}).get("id")

    product_ids = []

    # ---------------- ① 发起交易 ----------------
    print("\n---- ① POST /trades：发起交易（落 PENDING，商品保持公开，确认即占用）----")
    prod = publish_on_sale(f"{tag} 交易用显示器", 150)
    product_ids.append(prod)
    prod_status = sql_scalar(f"SELECT status FROM product WHERE id={prod};")
    check(prod_status == "ON_SALE", "测试商品已置为在售（隔离审核链路，专测交易）", detail=str(prod_status))
    conv = start_conv(prod, buyer_token)
    check(bool(conv), "买家对商品发起会话成功（交易前置）")

    _, body = call("POST", "/trades", {"conversationId": conv, "productId": prod, "remark": tag + " 周末面交"},
                   token=buyer_token, expect_http=200)
    vo = (body or {}).get("data") or {}
    trade_id = vo.get("id")
    check(bool(trade_id), "发起交易成功（拿到 id）")
    check(vo.get("status") == "PENDING" and vo.get("statusLabel") == "待确认",
          "初始状态 PENDING / 中文「待确认」", detail=f"{vo.get('status')}/{vo.get('statusLabel')}")
    check(vo.get("buyerId") == buyer_id and vo.get("sellerId") == seller_id,
          "买卖双方由会话/商品推导（不收前端值）")
    check(vo.get("peerId") == seller_id and vo.get("role") == "initiated",
          "买家视角对端/角色正确")
    check(float(vo.get("price")) == 150.0, "成交价 = 发起时商品价快照", detail=str(vo.get("price")))
    check(vo.get("canAccept") is False and vo.get("canCancel") is True,
          "买家此时不能确认、但可取消（可操作态由后端给）")
    check(sql_scalar(f"SELECT status FROM trade WHERE id={trade_id};") == "PENDING", "trade 行落 PENDING")
    check(sql_scalar(f"SELECT status FROM product WHERE id={prod};") == "ON_SALE",
          "确认即占用（2026-11-18 迭代十一）：发起不改商品状态，PENDING 阶段商品保持公开")
    call("GET", f"/products/{prod}", token=third_token, expect_http=200)
    check(True, "PENDING 阶段商品仍公开：路人详情 200")
    check(sql_int(f"SELECT COUNT(*) FROM trade WHERE product_id={prod};") == 1, "该商品只有 1 笔交易")

    # 交易编号长度
    trade_no = sql_scalar(f"SELECT trade_no FROM trade WHERE id={trade_id};") or ""
    check(0 < len(trade_no) <= 32, f"交易编号长度合规（{len(trade_no)} ≤ 32）", detail=trade_no)

    # ---------------- ② 发起的硬校验 ----------------
    print("\n---- ② 发起交易的硬校验（403 / 409 / 410 / 400 / 401）----")
    call("POST", "/trades", {"conversationId": conv, "productId": prod}, token=seller_token, expect_http=403)
    call("POST", "/trades", {"conversationId": conv, "productId": prod}, token=third_token, expect_http=403)
    call("POST", "/trades", {"conversationId": conv, "productId": prod}, token=None, expect_http=401)
    call("POST", "/trades", {"productId": prod}, token=buyer_token, expect_http=400)
    call("POST", "/trades", {"conversationId": conv}, token=buyer_token, expect_http=400)
    call("POST", "/trades", {"conversationId": 99999999, "productId": prod}, token=buyer_token, expect_http=410)
    # 商品与会话不一致 → 409（这一条先于"商品是否存在"判定，故传一个不存在的商品号也只是 409）
    call("POST", "/trades", {"conversationId": conv, "productId": 99999999}, token=buyer_token, expect_http=409)
    # 已有 active 交易 → 409
    call("POST", "/trades", {"conversationId": conv, "productId": prod}, token=buyer_token, expect_http=409)
    check(sql_int(f"SELECT COUNT(*) FROM trade WHERE product_id={prod};") == 1, "重复发起不新增交易行")

    # 迭代十一场景：PENDING 商品仍公开 → 第三方可开会话，但再发起交易被 409 拦下
    third_conv = start_conv(prod, third_token)
    check(bool(third_conv), "PENDING 商品仍公开：第三方可发起会话")
    call("POST", "/trades", {"conversationId": third_conv, "productId": prod}, token=third_token, expect_http=409)

    # 商品非在售 → 409（先建会话，再改状态）
    off = publish_on_sale(f"{tag} 会被下架的商品", 30)
    product_ids.append(off)
    off_conv = start_conv(off, buyer_token)
    sql(f"UPDATE product SET status='OFF_SHELF' WHERE id={off};")
    call("POST", "/trades", {"conversationId": off_conv, "productId": off}, token=buyer_token, expect_http=409)

    # 商品已被逻辑删除 → 410（会话还在，但商品读不到）
    gone = publish_on_sale(f"{tag} 会被删除的商品", 20)
    product_ids.append(gone)
    gone_conv = start_conv(gone, buyer_token)
    sql(f"UPDATE product SET deleted=1 WHERE id={gone};")
    call("POST", "/trades", {"conversationId": gone_conv, "productId": gone}, token=buyer_token, expect_http=410)

    # ---------------- ③ 卖家动作：accept → start → complete ----------------
    print("\n---- ③ accept / start / complete（商品随交易态联动）----")
    call("POST", f"/trades/{trade_id}/accept", None, token=buyer_token, expect_http=403)
    call("POST", f"/trades/{trade_id}/accept", None, token=third_token, expect_http=403)
    call("POST", f"/trades/99999999/accept", None, token=seller_token, expect_http=410)

    _, body = call("POST", f"/trades/{trade_id}/accept", None, token=seller_token, expect_http=200)
    check((body or {}).get("data", {}).get("status") == "TRADING", "卖家确认后交易直接为 TRADING（2026-11-18 简化）")
    check(sql_scalar(f"SELECT status FROM trade WHERE id={trade_id};") == "TRADING", "库中交易状态 TRADING")
    check(sql_scalar(f"SELECT status FROM product WHERE id={prod};") == "TRADING",
          "确认后商品同事务置为「交易中」（确认即占用：ON_SALE → TRADING）")
    # 迭代十一：TRADING 商品对非参与方统一 404（隐私 by 404，不暴露存在性）
    call("GET", f"/products/{prod}", token=third_token, expect_http=404)
    call("GET", f"/products/{prod}", token=None, expect_http=404)
    check(sql_scalar(f"SELECT accept_time IS NOT NULL FROM trade WHERE id={trade_id};") == "1",
          "accept_time 已落库")
    call("POST", f"/trades/{trade_id}/accept", None, token=seller_token, expect_http=409)
    # 商品已不在售 → 不得再发起
    call("POST", "/trades", {"conversationId": conv, "productId": prod}, token=buyer_token, expect_http=409)

    # 2026-11-18 状态机简化：start 接口已删除（确认即交易中），此处不再有 start 步骤

    # 2026-11-18 迭代十：完成前置 = 买家模拟支付
    call("POST", f"/trades/{trade_id}/pay", {"payMethod": "WECHAT"}, token=buyer_token, expect_http=200)
    _, body = call("POST", f"/trades/{trade_id}/complete", None, token=buyer_token, expect_http=200)
    check((body or {}).get("data", {}).get("status") == "COMPLETED", "买家确认收货后交易为 COMPLETED（2026-11-18 起仅买家可完成）")
    check(sql_scalar(f"SELECT status FROM trade WHERE id={trade_id};") == "COMPLETED", "库中交易状态 COMPLETED")
    check(sql_scalar(f"SELECT status FROM product WHERE id={prod};") == "SOLD",
          "完成交易同事务把商品置为「已售出」")
    check(sql_scalar(f"SELECT complete_time IS NOT NULL FROM trade WHERE id={trade_id};") == "1",
          "complete_time 已落库")
    # 终态拒绝后续流转
    call("POST", f"/trades/{trade_id}/complete", None, token=buyer_token, expect_http=409)
    call("POST", f"/trades/{trade_id}/cancel", None, token=buyer_token, expect_http=409)
    call("POST", f"/trades/{trade_id}/accept", None, token=seller_token, expect_http=409)
    # 已售出商品不得再交易
    call("POST", "/trades", {"conversationId": conv, "productId": prod}, token=buyer_token, expect_http=409)

    # ---------------- ④ 取消链路 + 交易中取消回退在售 ----------------
    print("\n---- ④ cancel：待确认取消 / 交易中取消（商品回退 ON_SALE）----")
    p2 = publish_on_sale(f"{tag} 交易用台灯", 60)
    product_ids.append(p2)
    conv2 = start_conv(p2, buyer_token)

    _, body = call("POST", "/trades", {"conversationId": conv2, "productId": p2}, token=buyer_token, expect_http=200)
    t2 = (body or {}).get("data", {}).get("id")
    call("POST", f"/trades/{t2}/cancel", {"reason": "偷看"}, token=third_token, expect_http=403)
    _, body = call("POST", f"/trades/{t2}/cancel", {"reason": tag + " 临时不买了"}, token=buyer_token, expect_http=200)
    check((body or {}).get("data", {}).get("status") == "CANCELLED", "买家取消后为 CANCELLED")
    check(sql_scalar(f"SELECT status FROM product WHERE id={p2};") == "ON_SALE",
          "待确认态取消不改商品状态（仍在售）")
    check(sql_scalar(f"SELECT cancel_reason FROM trade WHERE id={t2};") == tag + " 临时不买了",
          "取消原因已落库")
    call("POST", f"/trades/{t2}/cancel", None, token=buyer_token, expect_http=409)

    # 取消后可重新发起
    _, body = call("POST", "/trades", {"conversationId": conv2, "productId": p2}, token=buyer_token, expect_http=200)
    t3 = (body or {}).get("data", {}).get("id")
    check(t3 != t2, "取消后允许重新发起（是一笔新交易）")
    call("POST", f"/trades/{t3}/accept", None, token=seller_token, expect_http=200)
    check(sql_scalar(f"SELECT status FROM product WHERE id={p2};") == "TRADING", "确认后商品为交易中")
    check(sql_scalar(f"SELECT status FROM trade WHERE id={t3};") == "TRADING", "确认后交易直接为交易中")
    call("POST", f"/trades/{t3}/cancel", None, token=seller_token, expect_http=200)
    check(sql_scalar(f"SELECT status FROM trade WHERE id={t3};") == "CANCELLED", "交易中取消后交易为 CANCELLED")
    check(sql_scalar(f"SELECT status FROM product WHERE id={p2};") == "ON_SALE",
          "交易中取消后商品回退「在售」（TRADING → ON_SALE，P11 新增的回退边）")

    # ---------------- ⑤ 列表 / 详情 / 越权 ----------------
    print("\n---- ⑤ GET /trades 列表与详情、角色筛选、越权 ----")
    def records(token, extra=""):
        _, b = call("GET", f"/trades?pageSize=100{extra}", token=token, expect_http=200)
        return ((b or {}).get("data") or {}).get("records") or []

    a_list = records(buyer_token)
    check(any(r.get("id") == trade_id for r in a_list), "买家列表含该交易")
    check(all(r.get("role") == "initiated" for r in records(buyer_token, "&role=initiated")),
          "role=initiated 全部是我发起的")
    check(all(r.get("role") == "received" for r in records(seller_token, "&role=received")),
          "role=received 全部是我收到的")
    check(not any(r.get("id") == trade_id for r in records(third_token)),
          "第三方列表不含他人交易")
    check(all(r.get("status") == "COMPLETED" for r in records(buyer_token, "&status=COMPLETED")),
          "status=COMPLETED 筛选生效")
    by_product = records(buyer_token, f"&productId={p2}")
    check(len(by_product) == 2 and all(r.get("productId") == p2 for r in by_product),
          "productId 筛选生效（该商品 2 笔）", detail=str(len(by_product)))

    call("GET", "/trades?role=whatever", token=buyer_token, expect_http=400)
    call("GET", "/trades?status=NOT_A_STATUS", token=buyer_token, expect_http=400)
    call("GET", f"/trades/{trade_id}", token=third_token, expect_http=403)
    call("GET", "/trades/99999999", token=buyer_token, expect_http=410)
    call("GET", "/trades", token=None, expect_http=401)
    call("GET", f"/trades/{trade_id}", token=None, expect_http=401)
    _, body = call("GET", f"/trades/{trade_id}", token=seller_token, expect_http=200)
    det = (body or {}).get("data") or {}
    check(det.get("role") == "received" and det.get("canCancel") is False,
          "卖家视角 role=received 且终态不可取消")

    # ---------------- 清理 ----------------
    print("\n---- 清理 ----")
    sql("DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%') "
        "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%');")
    sql("DELETE FROM message WHERE conversation_id IN "
        "(SELECT id FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%') "
        "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%'));")
    sql("DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%') "
        "OR seller_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%');")
    sql("DELETE FROM product WHERE title LIKE 'P11SMK%';")
    sql("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p11smoke%');")
    sql("DELETE FROM user WHERE username LIKE 'p11smoke%';")

    left_users = sql_int("SELECT COUNT(*) FROM user WHERE username LIKE 'p11smoke%';") or 0
    left_products = sql_int("SELECT COUNT(*) FROM product WHERE title LIKE 'P11SMK%';") or 0
    left_trades = sql_int("SELECT COUNT(*) FROM trade t JOIN product p ON t.product_id=p.id "
                          "WHERE p.title LIKE 'P11SMK%';") or 0
    left_conv = sql_int("SELECT COUNT(*) FROM conversation c JOIN product p ON c.product_id=p.id "
                        "WHERE p.title LIKE 'P11SMK%';") or 0
    check(left_users == 0, "p11smoke 用户清理干净", detail=str(left_users))
    check(left_products == 0, "P11SMK 商品清理干净", detail=str(left_products))
    check(left_trades == 0, "交易无残留", detail=str(left_trades))
    check(left_conv == 0, "会话无残留", detail=str(left_conv))

    print(f"\n===== P11 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
