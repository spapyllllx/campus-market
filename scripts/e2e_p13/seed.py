#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P13 交易评价 —— 浏览器 E2E 数据播种（scripts/e2e_p13/seed.py）。

造数覆盖评价业务的四种状态（查看者 = 买家 B，卖家 = S）：
| trade | 状态       | 买家B已评 | 卖家S已评 | E2E 用途 |
|-------|-----------|----------|----------|----------|
| T1    | COMPLETED | 否       | 否       | 正向「去评价」：B 评 → 卡片变「我已评价」；随后 S 评 → 双方已评 |
| T2    | COMPLETED | 是(5★)   | 否       | 负向：B 卡片显示「我已评价」，**无去评价按钮** |
| T3    | COMPLETED | 是(4★)   | 是(4★)   | 负向：双方已评，**无去评价按钮** |
| T4    | TRADING   | 否       | 否       | 负向：未完成交易 canReview=false，**无去评价按钮** |

另造一个 fresh 账号（无任何交易/评价）用于「我的评价」空态断言。

交易全部走真实接口推进（createTrade→accept→start→complete/cancel），**不改 trade.status**；
唯一用 SQL 的地方：把**商品**置 ON_SALE（隔离 P7/P8 审核链路，与 p11_smoke / e2e_p12 同一手法）。

写入 seed.json 的期望值供 run_e2e.sh 做确定性断言。

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p13/seed.py
清理：
    python scripts/e2e_p13/cleanup.py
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
    buyer = "e2etp13buyer" + stamp
    seller = "e2etp13seller" + stamp
    fresh = "e2etp13fresh" + stamp
    tag = "E2EP13" + stamp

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

    b_token, b_id = reg_login(buyer, "E2E评价买家")
    s_token, s_id = reg_login(seller, "E2E评价卖家")
    f_token, _ = reg_login(fresh, "E2E评价零评价")
    print(f"买家 {buyer}(id={b_id}) / 卖家 {seller}(id={s_id}) / 零评价 {fresh} 注册登录完成")

    # 指纹自检：带令牌访问 GET /reviews，旧代码（无 /reviews 处理器）→ 404
    fp_status, fp_body = call("GET", "/reviews?pageSize=1", token=b_token)
    if fp_status == 404:
        print("[致命] 8081 上运行的是 P13 之前的旧代码（无 /reviews 处理器）—— 请重启后端后重试")
        sys.exit(4)
    if fp_status != 200:
        print(f"[致命] /reviews 探活失败：HTTP {fp_status} {fp_body}")
        sys.exit(4)
    print("指纹自检通过：/reviews 已存在（8081 上是含 P13 的代码）")

    def publish(title):
        _, body = call("POST", "/products", {
            "categoryId": child, "title": title, "description": "P13 评价 E2E 造数用商品",
            "price": 100, "originalPrice": 299, "conditionLevel": "LIKE_NEW",
            "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}, token=s_token)
        pid = ((body or {}).get("data") or {}).get("id")
        if not pid:
            print(f"[致命] 发布商品失败 {title}：{body}")
            sys.exit(3)
        return pid

    p1 = publish(f"{tag} 待评价显示器")   # T1
    p2 = publish(f"{tag} 买家已评台灯")   # T2
    p3 = publish(f"{tag} 双方已评键盘")   # T3
    p4 = publish(f"{tag} 进行中商品")      # T4
    mysql(f"UPDATE product SET status='ON_SALE' WHERE id IN ({p1},{p2},{p3},{p4});")
    print("已发布 4 件商品并置 ON_SALE")

    def conv(pid, token=b_token):
        status, body = call("POST", "/conversations", {"productId": pid}, token=token)
        if status != 200:
            print(f"[致命] 建会话失败 product={pid}：HTTP {status} {body}")
            sys.exit(3)
        return ((body or {}).get("data") or {}).get("id")

    def create_trade(pid):
        cid = conv(pid)
        status, body = call("POST", "/trades", {"conversationId": cid, "productId": pid}, token=b_token)
        if status != 200:
            print(f"[致命] 发起交易失败 product={pid}：HTTP {status} {body}")
            sys.exit(3)
        return (body or {}).get("data") or {}

    def act(tid, action, token, payload=None):
        status, body = call("POST", f"/trades/{tid}/{action}", payload, token=token)
        if status != 200:
            print(f"[致命] {action} 失败 trade={tid}：HTTP {status} {body}")
            sys.exit(3)
        return (body or {}).get("data") or {}

    def to_completed(tid):
        act(tid, "accept", s_token)
        act(tid, "start", s_token)
        act(tid, "complete", b_token)

    # T1 双方未评；T2 买家已评；T3 双方已评；T4 进行中
    t1 = create_trade(p1); to_completed(t1["id"])
    t2 = create_trade(p2); to_completed(t2["id"])
    t3 = create_trade(p3); to_completed(t3["id"])
    t4 = create_trade(p4); act(t4["id"], "accept", s_token); act(t4["id"], "start", s_token)

    # 预评（走真实接口，reviewee 由后端推导）
    call("POST", "/reviews", {"tradeId": t2["id"], "rating": 5, "content": tag + " 预评-买家"}, token=b_token)
    call("POST", "/reviews", {"tradeId": t3["id"], "rating": 4, "content": tag + " 预评-买家"}, token=b_token)
    call("POST", "/reviews", {"tradeId": t3["id"], "rating": 4, "content": tag + " 预评-卖家"}, token=s_token)

    expect = {
        "sellerAllTotal": 4,            # S 参与的 4 笔交易
        "completedCount": 3,           # T1/T2/T3
        "inProgressCount": 1,          # T4
        "t1Id": t1["id"],              # 正向去评价目标
        "t2Id": t2["id"],              # 买家已评（负向：无去评价按钮）
        "t3Id": t3["id"],              # 双方已评（负向：无去评价按钮）
        "t4Id": t4["id"],              # 进行中（负向：canReview=false）
        "buyerWrittenBefore": 2,       # T2 + T3（E2E 评 T1 后变 3）
        "buyerWrittenAfter": 3,        # + T1
        "buyerReceivedBefore": 1,      # T3 的卖家评价（S 评 T1 后变 2）
        "buyerReceivedAfter": 2,       # + T1 的卖家评价
        "sellerWrittenAfter": 2,       # T3 + T1（S 评 T1 后）
    }

    seed = {
        "tag": tag,
        "buyer": {"username": buyer, "password": PWD, "token": b_token, "id": b_id},
        "seller": {"username": seller, "password": PWD, "token": s_token, "id": s_id},
        "fresh": {"username": fresh, "password": PWD, "token": f_token, "id": _},
        "products": {"p1": p1, "p2": p2, "p3": p3, "p4": p4},
        "trades": {"t1": t1, "t2": t2, "t3": t3, "t4": t4},
        "expect": expect,
    }
    SEED_JSON = os.path.join(os.path.dirname(os.path.abspath(__file__)), "seed.json")
    with open(SEED_JSON, "w", encoding="utf-8") as f:
        json.dump(seed, f, ensure_ascii=False, indent=2)
    print(f"已写入 {SEED_JSON}")
    print(f"造数完成：4 笔交易（T1 待评价 / T2 买家已评 / T3 双方已评 / T4 进行中）；零评价账号 {fresh}")
    print("下一步：bash scripts/e2e_p13/run_e2e.sh")


if __name__ == "__main__":
    main()
