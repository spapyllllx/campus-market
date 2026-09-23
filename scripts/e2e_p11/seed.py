#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P11 浏览器 E2E —— 数据播种（scripts/e2e_p11/seed.py）。

只造「买家 + 卖家 + 一件在售商品」三样前置数据，并把凭据写到 seed.json，
供浏览器端真实点击流（发起交易 → 卖家确认 → 卖家开始 → 买家完成）使用。

商品状态显式置为 ON_SALE（隔离 P7/P8 审核链路，专注测交易，与 p11_smoke 同思路）。

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p11/seed.py
清理：
    python scripts/e2e_p11/cleanup.py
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
    buyer = "e2etbuyer" + stamp
    seller = "e2etseller" + stamp
    tag = "E2EP11" + stamp

    def reg_login(username, nickname):
        call("POST", "/auth/register", {"username": username, "password": PWD, "nickname": nickname})
        _, body = call("POST", "/auth/login", {"username": username, "password": PWD})
        d = (body or {}).get("data") or {}
        return d.get("token"), (d.get("user") or {}).get("id")

    status, tree = call("GET", "/categories/tree")
    if status != 200:
        print("[致命] 后端 /api/categories/tree 不通（HTTP=%s）—— 请先 cd backend && mvn spring-boot:run" % status)
        sys.exit(3)
    child = None
    for node in (tree or {}).get("data") or []:
        for c in node.get("children") or []:
            child = c.get("id")
            break
        if child:
            break

    b_token, b_id = reg_login(buyer, "E2E交易买家")
    s_token, s_id = reg_login(seller, "E2E交易卖家")
    print(f"买家 {buyer}(id={b_id}) / 卖家 {seller}(id={s_id}) 注册登录完成")

    _, body = call("POST", "/products", {
        "categoryId": child, "title": f"{tag} 九成新机械键盘",
        "description": "自用一年，手感完好，因换设备转让", "price": 168,
        "originalPrice": 499, "conditionLevel": "LIKE_NEW",
        "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}, token=s_token)
    prod_id = ((body or {}).get("data") or {}).get("id")
    mysql(f"UPDATE product SET status='ON_SALE' WHERE id={prod_id};")
    print(f"商品 id={prod_id} 已置 ON_SALE")

    seed = {
        "buyer": {"username": buyer, "password": PWD, "token": b_token, "id": b_id},
        "seller": {"username": seller, "password": PWD, "token": s_token, "id": s_id},
        "product": {"id": prod_id, "title": f"{tag} 九成新机械键盘"},
    }
    with open(SEED_JSON, "w", encoding="utf-8") as f:
        json.dump(seed, f, ensure_ascii=False, indent=2)
    print(f"已写入 {SEED_JSON}")
    print("下一步：bash scripts/e2e_p11/run_e2e.sh")


if __name__ == "__main__":
    main()
