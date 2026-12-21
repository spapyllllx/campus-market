#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P15 管理员数据统计 —— 浏览器 E2E 数据播种（scripts/e2e_p15/seed.py）。

造数目的：让「统计页上的数字 = 真实业务数据」在真实 UI 上可见且可断言。

| 账号   | 动作                                              |
|--------|---------------------------------------------------|
| buyer  | 注册登录；买下 seller 的商品；给 seller 评 5★     |
| seller | 注册登录；发布 1 件商品（完整描述 → AI 通过在售） |
| admin  | 从环境变量取（CAMPUS_ADMIN_USERNAME/PASSWORD），不写入本文件 |

播种完成后，从数据库实况读出 userTotal / productTotal / tradeTotal /
tradeCompleted / reviewTotal / aiAuditTotal 写入 seed.json 的 expect ——
run_e2e.sh 拿这些值去断言统计页 UI 上显示的数字（UI 数字 == 库实况）。

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p15/seed.py
清理：
    python scripts/e2e_p15/cleanup.py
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
    admin_user = os.environ.get("CAMPUS_ADMIN_USERNAME", "admin")
    admin_pwd = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_pwd:
        print("错误：缺少 CAMPUS_ADMIN_PASSWORD（应在 docker/.env 中）")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    buyer = "e2etp15buyer" + stamp
    seller = "e2etp15seller" + stamp
    tag = "E2EP15" + stamp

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
        print(f"[致命] 后端 /api/categories/tree 不通（HTTP={status}）—— 请先启动后端")
        sys.exit(3)
    child = None
    for node in (tree or {}).get("data") or []:
        for c in node.get("children") or []:
            child = c.get("id")
            break
        if child:
            break

    b_token, b_id = reg_login(buyer, "E2E统计买家")
    s_token, s_id = reg_login(seller, "E2E统计卖家")
    print(f"买家 {buyer}(id={b_id}) / 卖家 {seller}(id={s_id}) 注册登录完成")

    # 管理员登录 + 指纹自检：P15 新增 GET /admin/stats/overview，旧代码 → 404
    a_status, a_body = call("POST", "/auth/login", {"username": admin_user, "password": admin_pwd})
    if a_status != 200:
        print(f"[致命] 管理员登录失败：HTTP {a_status} {a_body}")
        sys.exit(3)
    admin_token = (a_body or {}).get("data") or {}
    admin_token = admin_token.get("token")
    fp_status, _ = call("GET", "/admin/stats/overview", token=admin_token)
    if fp_status == 404:
        print("[致命] 8081 上运行的是 P15 之前的旧代码（无 /admin/stats/overview）—— 请重启后端后重试")
        sys.exit(4)
    if fp_status != 200:
        print(f"[致命] 统计接口探活失败：HTTP {fp_status}")
        sys.exit(4)
    print("指纹自检通过：/admin/stats/overview 已存在（8081 上是含 P15 的代码）")

    # 商品：完整描述（无图 = 20 分 LOW）→ AI PASS → ON_SALE（走真实审核链路，正好贡献 AI 统计）
    status, body = call("POST", "/products", {
        "categoryId": child, "title": f"{tag} 统计用台灯",
        "description": tag + " 九成新自用闲置，功能完好无维修史，可到校内面交验货",
        "price": 60, "originalPrice": 120, "conditionLevel": "LIKE_NEW",
        "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}, token=s_token)
    pid = ((body or {}).get("data") or {}).get("id")
    if not pid:
        print(f"[致命] 发布商品失败：{body}")
        sys.exit(3)
    st = mysql(f"SELECT status FROM product WHERE id={pid};")
    if st != "ON_SALE":
        print(f"[致命] 商品应经 AI 审核直接在售，实际 {st}")
        sys.exit(5)
    print(f"商品已发布并 AI 审核通过（id={pid}，ON_SALE）")

    # 交易：发起 → 确认（即交易中，2026-11-18 简化）→ 完成
    status, body = call("POST", "/conversations", {"productId": pid}, token=b_token)
    cid = ((body or {}).get("data") or {}).get("id")
    status, body = call("POST", "/trades", {"conversationId": cid, "productId": pid}, token=b_token)
    tid = ((body or {}).get("data") or {}).get("id")
    for action, token in (("accept", s_token), ("pay", b_token), ("complete", b_token)):
        payload = {"payMethod": "WECHAT"} if action == "pay" else None
        status, body = call("POST", f"/trades/{tid}/{action}", payload, token=token)
        if status != 200:
            print(f"[致命] {action} 失败：HTTP {status} {body}")
            sys.exit(3)
    print(f"交易已完成（id={tid}），商品应转 SOLD")

    # 双向评价：买家 5★ 卖家、卖家 1★ 买家
    for rating, token in ((5, b_token), (1, s_token)):
        status, body = call("POST", "/reviews",
                            {"tradeId": tid, "rating": rating, "content": f"{tag} 评价{rating}星"}, token=token)
        if status != 200:
            print(f"[致命] 评价失败（{rating}星）：HTTP {status} {body}")
            sys.exit(3)

    # 播种完成 → 从库实况读期望值（UI 数字必须等于这些值）
    expect = {
        "userTotal": int(mysql("SELECT COUNT(*) FROM user;")),
        "productTotal": int(mysql("SELECT COUNT(*) FROM product WHERE deleted=0;")),
        "productOnSale": int(mysql("SELECT COUNT(*) FROM product WHERE deleted=0 AND status='ON_SALE';")),
        "tradeTotal": int(mysql("SELECT COUNT(*) FROM trade;")),
        "tradeCompleted": int(mysql("SELECT COUNT(*) FROM trade WHERE status='COMPLETED';")),
        "reviewTotal": int(mysql("SELECT COUNT(*) FROM review WHERE deleted=0;")),
        "aiAuditTotal": int(mysql("SELECT COUNT(*) FROM product_audit WHERE audit_source='AI';")),
        "manualReviewCount": int(mysql("SELECT COUNT(*) FROM product_audit WHERE audit_source='MANUAL';")),
    }

    seed = {
        "tag": tag,
        "buyer": {"username": buyer, "password": PWD, "id": b_id},
        "seller": {"username": seller, "password": PWD, "id": s_id},
        "products": {"p1": pid},
        "trades": {"t1": tid},
        "expect": expect,
    }
    SEED_JSON = os.path.join(os.path.dirname(os.path.abspath(__file__)), "seed.json")
    with open(SEED_JSON, "w", encoding="utf-8") as f:
        json.dump(seed, f, ensure_ascii=False, indent=2)
    print(f"已写入 {SEED_JSON}")
    print(f"库实况期望：userTotal={expect['userTotal']} productTotal={expect['productTotal']} "
          f"tradeTotal={expect['tradeTotal']} reviewTotal={expect['reviewTotal']}")
    print("下一步：bash scripts/e2e_p15/run_e2e.sh")


if __name__ == "__main__":
    main()
