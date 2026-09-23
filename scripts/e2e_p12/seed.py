#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P12「我的交易」浏览器 E2E —— 数据播种（scripts/e2e_p12/seed.py）。

造 12 笔交易（覆盖 5 个状态 + 双 role），并把"可判的期望值"写进 seed.json，
供 run_e2e.sh 做确定性断言（期望值不写死在 shell 里，避免两处漂移）。

为什么是 12 笔：前端 pageSize 固定 10 → **必须 >10 才有第 2 页**，
否则"分页"只能在接口层验过（P5 的教训）。

交易全部**走真实接口**推进（createTrade → accept → start → complete / cancel），
**不直接改 trade.status** —— 直连改状态会绕过状态机、并让 product.status 与交易状态脱钩，
造出来的数据本身就是脏的（P12 开工指令 §六 第 6 条）。

唯一用 SQL 的地方：把**商品**置 ON_SALE（隔离 P7/P8 审核链路，与 p11_smoke / e2e_p11 同一手法）。

造数规划（查看者 = SELLER，S 同时是 9 笔的卖家 + 3 笔的买家）：

| # | 买卖 | 商品 | 终态 | 怎么走到 |
|---|---|---|---|---|
| 1-4 | B买S01..S04 | COMPLETED | accept→start→complete |
| 5 | B买S05 | CANCELLED | 买家在 PENDING 取消 |
| 6 | B买S06 | CANCELLED | accept→start→卖家在 TRADING 取消 |
| 7 | B买S07 | ACCEPTED | 仅 accept |
| 8 | B买S08 | TRADING | accept→start |
| 9 | S买B01 | COMPLETED | (B 是卖家) accept→start→complete |
| 10 | S买B02 | CANCELLED | 买家(S)在 PENDING 取消 |
| 11 | S买B03 | ACCEPTED | (B 是卖家) 仅 accept |
| 12 | B买S09 | PENDING | 只发起（**最后创建** → 列表首条；留给浏览器端做"确认交易"动作） |

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p12/seed.py
清理：
    python scripts/e2e_p12/cleanup.py
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8081/api"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

SEED_DIR = os.path.dirname(os.path.abspath(__file__))
SEED_JSON = os.path.join(SEED_DIR, "seed.json")

PWD = "Test@123456"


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
        return e.code, json.loads(e.read().decode("utf-8", errors="replace"))


def mysql(statement):
    r = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}",
         "--default-character-set=utf8mb4", "campus_market", "-N", "-e", statement],
        capture_output=True)
    return (r.stdout or b"").decode("utf-8", errors="replace").strip()


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    buyer = "e2etp12buyer" + stamp
    seller = "e2etp12seller" + stamp
    tag = "E2EP12" + stamp

    def reg_login(username, nickname):
        call("POST", "/auth/register", {"username": username, "password": PWD, "nickname": nickname})
        status, body = call("POST", "/auth/login", {"username": username, "password": PWD})
        if status != 200:
            print(f"[致命] 登录失败 {username}：HTTP {status} {body}")
            sys.exit(3)
        d = (body or {}).get("data") or {}
        return d.get("token"), (d.get("user") or {}).get("id")

    status, tree = call("GET", "/categories/tree")
    if status != 200:
        print("[致命] 后端 /api/categories/tree 不通（HTTP=%s）—— 请先启动后端" % status)
        sys.exit(3)
    child = None
    for node in (tree or {}).get("data") or []:
        for c in node.get("children") or []:
            child = c.get("id")
            break
        if child:
            break

    b_token, b_id = reg_login(buyer, "E2E交易记录买家")
    s_token, s_id = reg_login(seller, "E2E交易记录卖家")
    print(f"买家 {buyer}(id={b_id}) / 卖家 {seller}(id={s_id}) 注册登录完成")

    # 指纹自检：确认 8081 上跑的是**含 P12 多值 status** 的代码。
    # P11 的单值实现会把 "PENDING,ACCEPTED,TRADING" 当成一个非法枚举名 → 400；
    # 看到 400 就说明跑的是旧代码，此时造数出来的数据会让 E2E 得出错误结论。
    # ⚠️ 不能用"未登录 401"判活：鉴权发生在 HandlerMapping 之前，旧代码同样 401。
    fp_status, fp_body = call("GET", "/trades?pageSize=1&status=PENDING,ACCEPTED,TRADING", token=b_token)
    if fp_status == 400:
        print("[致命] 8081 上运行的是 P11 之前的旧代码（多值 status 被拒为 400）—— 请重启后端后重试")
        sys.exit(4)
    if fp_status != 200:
        print(f"[致命] /trades 探活失败：HTTP {fp_status} {fp_body}")
        sys.exit(4)
    print("指纹自检通过：多值 status 已被接受（8081 上是含 P12 的代码）")

    def publish(owner_token, code, title_suffix):
        _, body = call("POST", "/products", {
            "categoryId": child, "title": f"{tag} {code} {title_suffix}",
            "description": "P12 交易记录 E2E 造数用商品", "price": 100,
            "originalPrice": 299, "conditionLevel": "LIKE_NEW",
            "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}, token=owner_token)
        pid = ((body or {}).get("data") or {}).get("id")
        if not pid:
            print(f"[致命] 发布商品失败 {code}：{body}")
            sys.exit(3)
        return pid

    # 卖家 S 发 9 件（S01..S09），买家 B 发 3 件（B01..B03）
    s_products = {f"S{i:02d}": publish(s_token, f"S{i:02d}", "卖家发布的商品") for i in range(1, 10)}
    b_products = {f"B{i:02d}": publish(b_token, f"B{i:02d}", "买家发布的商品") for i in range(1, 4)}
    all_products = list(s_products.values()) + list(b_products.values())
    ids = ",".join(str(p) for p in all_products)
    # 隔离审核链路：直接置 ON_SALE（与 p11_smoke / e2e_p11 同一手法）
    mysql(f"UPDATE product SET status='ON_SALE' WHERE id IN ({ids});")
    print(f"已发布 {len(all_products)} 件商品并置 ON_SALE")

    def conv_of(buyer_token, product_id):
        status, body = call("POST", "/conversations", {"productId": product_id}, token=buyer_token)
        if status != 200:
            print(f"[致命] 建会话失败 product={product_id}：HTTP {status} {body}")
            sys.exit(3)
        return ((body or {}).get("data") or {}).get("id")

    def create_trade(buyer_token, product_id):
        cid = conv_of(buyer_token, product_id)
        status, body = call("POST", "/trades", {"conversationId": cid, "productId": product_id},
                            token=buyer_token)
        if status != 200:
            print(f"[致命] 发起交易失败 product={product_id}：HTTP {status} {body}")
            sys.exit(3)
        return (body or {}).get("data") or {}

    def act(token, trade_id, action, payload=None):
        status, body = call("POST", f"/trades/{trade_id}/{action}", payload, token=token)
        if status != 200:
            print(f"[致命] {action} 失败 trade={trade_id}：HTTP {status} {body}")
            sys.exit(3)
        return (body or {}).get("data") or {}

    trades = {}

    def run(key, buyer_token, seller_token, product_id, plan):
        t = create_trade(buyer_token, product_id)
        tid = t.get("id")
        trades[key] = {"id": tid, "tradeNo": t.get("tradeNo"), "productId": product_id}
        for step in plan:
            if step == "accept":
                act(seller_token, tid, "accept")
            elif step == "start":
                act(seller_token, tid, "start")
            elif step == "complete":
                act(buyer_token, tid, "complete")
            elif step == "cancel":
                act(buyer_token, tid, "cancel", {"reason": f"{tag} E2E 造数取消"})
        return tid

    # 1-4：B 买 S01..S04 → COMPLETED
    for i in range(1, 5):
        run(f"S{i:02d}", b_token, s_token, s_products[f"S{i:02d}"], ["accept", "start", "complete"])
    # 5：B 买 S05 → CANCELLED（PENDING 取消）
    run("S05", b_token, s_token, s_products["S05"], ["cancel"])
    # 6：B 买 S06 → CANCELLED（TRADING 取消，商品回退 ON_SALE）
    run("S06", b_token, s_token, s_products["S06"], ["accept", "start", "cancel"])
    # 7：B 买 S07 → ACCEPTED
    run("S07", b_token, s_token, s_products["S07"], ["accept"])
    # 8：B 买 S08 → TRADING
    run("S08", b_token, s_token, s_products["S08"], ["accept", "start"])
    # 9：S 买 B01 → COMPLETED（此时 B 是卖家，所以 accept/start 用 B 的令牌）
    run("B01", s_token, b_token, b_products["B01"], ["accept", "start", "complete"])
    # 10：S 买 B02 → CANCELLED（PENDING 取消）
    run("B02", s_token, b_token, b_products["B02"], ["cancel"])
    # 11：S 买 B03 → ACCEPTED
    run("B03", s_token, b_token, b_products["B03"], ["accept"])
    # 12：B 买 S09 → PENDING。**最后一个创建** → 列表首条（create_time DESC, id DESC）
    newest = create_trade(b_token, s_products["S09"])
    trades["S09"] = {"id": newest.get("id"), "tradeNo": newest.get("tradeNo"),
                     "productId": s_products["S09"]}

    # 期望值（供 run_e2e.sh 断言；只写"可判的确定性数字"，不写"大概"）
    expect = {
        "sellerAllTotal": 12,          # S 参与的全部交易
        "sellerInitiated": 3,          # S 发起的（B01/B02/B03）
        "sellerReceived": 9,           # S 收到的（S01..S09）
        "inProgress": 4,               # PENDING 1 + ACCEPTED 2 + TRADING 1
        "inProgressInitiated": 1,      # role=initiated 且进行中（B03 已接受）
        "inProgressReceived": 3,       # role=received 且进行中（S07/S08/S09）
        "completed": 5,                # #1-4 + #9
        "cancelled": 3,                # #5/#6/#10
        "page1Cards": 10,              # pageSize=10
        "page2Cards": 2,
        "newestTradeNo": trades["S09"]["tradeNo"],
        "newestProductTitle": f"{tag} S09 卖家发布的商品",
        "actionProductId": s_products["S09"],
        "emptyCaseProductId": b_products["B01"],   # 该商品只有 1 笔（已完成）→ 切"进行中"必为空
        # 详情页断言专用：S05 的 PENDING 交易已被取消 → 商品仍 ON_SALE（公开可见）、
        # 且"买家"不是它的所有者 → 详情页会渲染「收藏商品 / 联系卖家 / 发起交易」那一套操作区。
        # （不能用 S01：它已完成 → 商品 SOLD → 非公开，非所有者打开会拿到 403 而没有操作区。）
        "detailProductId": s_products["S05"],
    }

    seed = {
        "tag": tag,
        "buyer": {"username": buyer, "password": PWD, "token": b_token, "id": b_id},
        "seller": {"username": seller, "password": PWD, "token": s_token, "id": s_id},
        "products": {"seller": s_products, "buyer": b_products},
        "trades": trades,
        "expect": expect,
    }
    with open(SEED_JSON, "w", encoding="utf-8") as f:
        json.dump(seed, f, ensure_ascii=False, indent=2)
    print(f"已写入 {SEED_JSON}")
    print(f"造数完成：12 笔交易；最新一笔 tradeNo={expect['newestTradeNo']}")
    print("下一步：bash scripts/e2e_p12/run_e2e.sh")


if __name__ == "__main__":
    main()
