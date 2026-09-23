#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P11 浏览器 E2E —— 数据清理（scripts/e2e_p11/cleanup.py）。

删除 seed.py 造出的 e2e 测试数据（用户 e2etbuyer%/e2etseller%、商品 E2EP11%，
以及其交易/会话/消息）。用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p11/cleanup.py
"""
import os
import subprocess
import sys

TAG = "E2EP11%"
USER_LIKE = "username LIKE 'e2etbuyer%' OR username LIKE 'e2etseller%'"


def mysql(statement):
    r = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}",
         "--default-character-set=utf8mb4", "campus_market", "-N", "-e", statement],
        capture_output=True)
    return (r.stdout or b"").decode("utf-8", errors="replace").strip()


def count(sql):
    try:
        return int(mysql(sql) or 0)
    except ValueError:
        return None


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：请先 source scripts/dev-env.sh")
        sys.exit(2)

    # 交易 / 会话 / 消息 —— 先按"商品标题"定位，再删用户
    mysql(f"DELETE FROM trade WHERE product_id IN (SELECT id FROM product WHERE title LIKE '{TAG}');")
    mysql("DELETE FROM message WHERE conversation_id IN "
          f"(SELECT c.id FROM conversation c JOIN product p ON c.product_id=p.id WHERE p.title LIKE '{TAG}');")
    mysql(f"DELETE FROM conversation WHERE product_id IN (SELECT id FROM product WHERE title LIKE '{TAG}');")
    mysql(f"DELETE FROM product WHERE title LIKE '{TAG}';")
    mysql(f"DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE {USER_LIKE});")
    mysql(f"DELETE FROM user WHERE {USER_LIKE};")

    left_users = count(f"SELECT COUNT(*) FROM user WHERE {USER_LIKE};")
    left_prod = count(f"SELECT COUNT(*) FROM product WHERE title LIKE '{TAG}';")
    left_trade = count(
        f"SELECT COUNT(*) FROM trade t JOIN product p ON t.product_id=p.id WHERE p.title LIKE '{TAG}';")
    print(f"清理结果：残留 e2e 用户={left_users} 残留 {TAG} 商品={left_prod} 残留交易={left_trade}")
    sys.exit(0 if (left_users == 0 and left_prod == 0 and left_trade == 0) else 1)


if __name__ == "__main__":
    main()
