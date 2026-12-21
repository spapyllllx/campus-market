#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P14 用户信誉分 —— 浏览器 E2E 数据播种（scripts/e2e_p14/seed.py）。

造数目的：让「信誉分随评价变化」这件事在真实 UI 上可见且可断言。

| 账号   | 角色 | 交易 | 收到的评价      | 信誉分      |
|--------|------|------|----------------|------------|
| seller | 卖家 | 2 笔已完成 | T2 的 1★（seed 预置） | 100-2 = 98 |
| buyer  | 买家 | 2 笔已完成 | 0（他只发出评价）     | 100        |
| fresh  | 无   | 0    | 0              | 100        |

E2E 会再让 buyer 在 UI 上给 T1 打 1★，此时 seller 应变成 98-2 = 96 —— 这条
「评价 → 分数实时变化」的链路是本阶段唯一真正需要浏览器验证的东西。

交易全部走真实接口推进（createTrade→accept→start→complete），不改 trade.status；
唯一用 SQL 的地方：把商品置 ON_SALE（隔离 P7/P8 审核链路，与 p11_smoke / e2e_p12 / e2e_p13 同一手法）。

写入 seed.json 的期望值供 run_e2e.sh 做确定性断言。

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p14/seed.py
清理：
    python scripts/e2e_p14/cleanup.py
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
    buyer = "e2etp14buyer" + stamp
    seller = "e2etp14seller" + stamp
    fresh = "e2etp14fresh" + stamp
    tag = "E2EP14" + stamp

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

    b_token, b_id = reg_login(buyer, "E2E信誉买家")
    s_token, s_id = reg_login(seller, "E2E信誉卖家")
    f_token, f_id = reg_login(fresh, "E2E信誉零交易")
    print(f"买家 {buyer}(id={b_id}) / 卖家 {seller}(id={s_id}) / 零交易 {fresh}(id={f_id}) 注册登录完成")

    # 指纹自检：P14 新增 GET /users/{id}/credit，旧代码没有这个处理器 → 404
    fp_status, fp_body = call("GET", f"/users/{s_id}/credit", token=b_token)
    if fp_status == 404:
        print("[致命] 8081 上运行的是 P14 之前的旧代码（无 /users/{id}/credit）—— 请重启后端后重试")
        sys.exit(4)
    if fp_status != 200:
        print(f"[致命] 信誉接口探活失败：HTTP {fp_status} {fp_body}")
        sys.exit(4)
    print("指纹自检通过：/users/{id}/credit 已存在（8081 上是含 P14 的代码）")

    def publish(title):
        _, body = call("POST", "/products", {
            "categoryId": child, "title": title, "description": "P14 信誉 E2E 造数用商品",
            "price": 100, "originalPrice": 299, "conditionLevel": "LIKE_NEW",
            "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}, token=s_token)
        pid = ((body or {}).get("data") or {}).get("id")
        if not pid:
            print(f"[致命] 发布商品失败 {title}：{body}")
            sys.exit(3)
        return pid

    p1 = publish(f"{tag} 待评价显示器")   # T1：E2E 里由买家在 UI 上评价
    p2 = publish(f"{tag} 已被差评台灯")   # T2：seed 预置 1 星
    mysql(f"UPDATE product SET status='ON_SALE' WHERE id IN ({p1},{p2});")
    print("已发布 2 件商品并置 ON_SALE")

    def create_trade(pid):
        status, body = call("POST", "/conversations", {"productId": pid}, token=b_token)
        if status != 200:
            print(f"[致命] 建会话失败 product={pid}：HTTP {status} {body}")
            sys.exit(3)
        cid = ((body or {}).get("data") or {}).get("id")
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
        # 2026-11-18 迭代十：完成前置 = 买家模拟支付
        act(tid, "pay", b_token, {"payMethod": "WECHAT"})
        act(tid, "complete", b_token)

    t1 = create_trade(p1); to_completed(t1["id"])
    t2 = create_trade(p2); to_completed(t2["id"])

    # 预评：买家给 T2 打 1 星（走真实接口，reviewee 由后端推导 = 卖家）→ 卖家 100-2=98
    status, body = call("POST", "/reviews",
                        {"tradeId": t2["id"], "rating": 1, "content": tag + " 预置差评"}, token=b_token)
    if status != 200:
        print(f"[致命] 预置评价失败：HTTP {status} {body}")
        sys.exit(3)

    # 回读确认重算真的生效（seed 阶段就把断言坐实，E2E 只负责看 UI）
    _, credit = call("GET", f"/users/{s_id}/credit", token=b_token)
    cd = (credit or {}).get("data") or {}
    if cd.get("creditScore") != 98:
        print(f"[致命] 预置 1★ 后卖家信誉分应为 98，实际 {cd.get('creditScore')} —— 重算钩子可能没生效")
        sys.exit(5)
    print(f"重算钩子自检通过：卖家信誉分 = {cd.get('creditScore')}（收到评价 {cd.get('receivedReviews')} 条）")

    expect = {
        "sellerScoreBefore": 98,       # 预置 1★ 后
        "sellerScoreAfter": 96,        # E2E 中买家再评 T1 的 1★ → -2
        "sellerReceivedBefore": 1,
        "sellerReceivedAfter": 2,
        "sellerBadBefore": 1,
        "sellerBadAfter": 2,
        "buyerScore": 100,             # 评价别人不影响自己的分
        "buyerReceived": 0,
        "freshScore": 100,
        "freshReceived": 0,
        "completedTrades": 2,          # 双方各完成 2 笔
        "freshCompleted": 0,
        "t1No": t1["tradeNo"],         # E2E 用它定位交易卡片（不渲染数字 id）
    }

    seed = {
        "tag": tag,
        "buyer": {"username": buyer, "password": PWD, "token": b_token, "id": b_id},
        "seller": {"username": seller, "password": PWD, "token": s_token, "id": s_id},
        "fresh": {"username": fresh, "password": PWD, "token": f_token, "id": f_id},
        "products": {"p1": p1, "p2": p2},
        "trades": {"t1": t1, "t2": t2},
        "expect": expect,
    }
    SEED_JSON = os.path.join(os.path.dirname(os.path.abspath(__file__)), "seed.json")
    with open(SEED_JSON, "w", encoding="utf-8") as f:
        json.dump(seed, f, ensure_ascii=False, indent=2)
    print(f"已写入 {SEED_JSON}")
    print(f"造数完成：2 笔已完成交易（T1 待评价 / T2 已 1★）；卖家当前 {expect['sellerScoreBefore']} 分")
    print("下一步：bash scripts/e2e_p14/run_e2e.sh")


if __name__ == "__main__":
    main()
