#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P16 全链路联调 —— 场景1（主链路）浏览器 E2E 数据播种（scripts/e2e_p16/seed.py）。

造数目的：在真实 UI 上走通「买家全新注册 → 搜索 → 详情 → 收藏 → 联系 → 发起交易
→ 卖家确认 → 完成 → 双方评价 → 信誉分更新」这条主链路，需要一份"已在售"的标的商品。

| 账号   | 动作                                                          |
|--------|---------------------------------------------------------------|
| seller | 注册登录；发布 1 件描述完整的商品（走真实 AI 审核 → ON_SALE）|
| admin  | 从环境变量取（CAMPUS_ADMIN_USERNAME/PASSWORD），不写入本文件   |
| buyer  | **不在此处造数**：场景1 要求"全新注册用户走全链路"，由 run_e2e.sh 在 UI 上注册 |

播种完成后，从库实况读出 productId / tag 写入 seed.json；run_e2e.sh 拿这些值
驱动浏览器走主链路，并在最后断言卖家信誉分（买家给卖家评 1★ → 100-2=98）。

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p16/seed.py
清理：
    python scripts/e2e_p16/cleanup.py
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
    seller = "e2etp16seller" + stamp
    tag = "E2EP16" + stamp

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
    if not child:
        print("[致命] 分类树为空，无法取到二级分类")
        sys.exit(3)

    s_token, s_id = reg_login(seller, "E2E主链路卖家")
    print(f"卖家 {seller}(id={s_id}) 注册登录完成")

    # 商品：完整描述（无图 = 20 分 LOW）→ AI PASS → ON_SALE（走真实审核链路）
    status, body = call("POST", "/products", {
        "categoryId": child, "title": f"{tag} 主链路台灯",
        "description": tag + " 九成新自用闲置，功能完好无维修史，可到校内面交验货，诚心出",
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

    seed = {
        "tag": tag,
        "seller": {"username": seller, "password": PWD, "id": s_id},
        "products": {"p1": pid},
        "expect": {
            "productId": pid,
            # 买家给卖家评 1★ → 卖家信誉分 100-2=98
            "sellerCreditAfterReview": 98,
        },
    }
    SEED_JSON = os.path.join(os.path.dirname(os.path.abspath(__file__)), "seed.json")
    with open(SEED_JSON, "w", encoding="utf-8") as f:
        json.dump(seed, f, ensure_ascii=False, indent=2)
    print(f"已写入 {SEED_JSON}")
    print(f"标的商品 id={pid} 关键字={tag}；卖家={seller}；买家将由 E2E 在 UI 上全新注册")
    print("下一步：bash scripts/e2e_p16/run_e2e.sh")


if __name__ == "__main__":
    main()
