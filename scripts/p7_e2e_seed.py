#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P7 浏览器 E2E —— 数据准备脚本（scripts/p7_e2e_seed.py）。

用途：真实启动后端（8081）后运行，造 P7 验收所需的两类账号并**保留**，
供 agent-browser 打开前端（5173）做真实浏览器验收。跑完不清库。

P7 与 P6 种子的关键差别：商品**不由种子造** ——
发布 → 同步审核 → 落终态正是 P7 的验收对象，必须由浏览器真实操作触发
（在发布页填表单提交），种子只负责把账号准备好。

造出来的东西：
  - 卖家 p7e2e<stamp>  ：浏览器用它登录，在发布页真实发布两件商品（干净 / 违禁词）
  - 买家 p7e2e<stamp>b ：浏览器用它登录，验证"未通过审核的商品别人看不到"

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    python scripts/p7_e2e_seed.py            # 造账号并打印 JSON
    python scripts/p7_e2e_seed.py --clean    # 清理全部 p7e2e 开头的测试数据（含商品/审核记录）
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8081/api"
PREFIX = "p7e2e"
PWD = "Test@123456"


def call(method, path, body=None, token=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=15) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8")
        try:
            return e.code, json.loads(raw or "{}")
        except json.JSONDecodeError:
            return e.code, {"raw": raw}


def do_clean():
    """清理：商品（级联清相册与审核记录）→ 用户。收藏在 P7 场景未产生，也顺带清一遍。"""
    statements = (
        f"DELETE FROM favorite WHERE user_id IN (SELECT id FROM user WHERE username LIKE '{PREFIX}%');"
        f"DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE '{PREFIX}%');"
        f"DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE '{PREFIX}%');"
        f"DELETE FROM user WHERE username LIKE '{PREFIX}%';"
    )
    r = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}",
         "--default-character-set=utf8mb4", "campus_market", "-e", statements],
        capture_output=True)
    err = (r.stderr or b"").decode("utf-8", errors="replace")
    # 密码告警不算失败
    real_err = [ln for ln in err.splitlines() if "insecure" not in ln]
    ok = r.returncode == 0 and not real_err
    print("清理 p7e2e 测试数据:", "成功" if ok else f"失败：{err.strip()[:300]}")
    return 0 if ok else 1


def main():
    if "--clean" in sys.argv:
        return do_clean()

    stamp = str(int(time.time()))[-6:]
    seller = PREFIX + stamp
    buyer = PREFIX + stamp + "b"

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": PWD, "nickname": nickname})
        _, body = call("POST", "/auth/login", {"username": username, "password": PWD})
        return (body or {}).get("data", {}).get("token")

    seller_token = register_and_login(seller, "P7 E2E 卖家")
    buyer_token = register_and_login(buyer, "P7 E2E 买家")
    if not seller_token or not buyer_token:
        print("注册/登录失败")
        return 1

    print(json.dumps({
        "seller_username": seller,
        "buyer_username": buyer,
        "password": PWD,
        # 浏览器发布用的商品标题前缀（唯一标记，公开搜索 / 行定位都用它）
        "tag": "P7E2E" + stamp,
        "frontend": "http://localhost:5173/",
        "clean_cmd": "python scripts/p7_e2e_seed.py --clean",
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
