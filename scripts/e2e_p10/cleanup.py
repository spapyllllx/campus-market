#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P10 浏览器 E2E —— 数据清理（scripts/e2e_p10/cleanup.py）。

删除 seed.py 造出的 e2e 测试数据（用户 e2ebuyer%/e2eseller%、商品 E2EP10%，
以及其会话/消息）。用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p10/cleanup.py
"""
import os
import subprocess
import sys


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

    mysql("DELETE FROM message WHERE conversation_id IN "
          "(SELECT c.id FROM conversation c JOIN product p ON c.product_id=p.id "
          " WHERE p.title LIKE 'E2EP10%');")
    mysql("DELETE FROM conversation WHERE product_id IN "
          "(SELECT id FROM product WHERE title LIKE 'E2EP10%');")
    mysql("DELETE FROM product WHERE title LIKE 'E2EP10%';")
    mysql("DELETE FROM user_credit WHERE user_id IN "
          "(SELECT id FROM user WHERE username LIKE 'e2ebuyer%' OR username LIKE 'e2eseller%');")
    mysql("DELETE FROM user WHERE username LIKE 'e2ebuyer%' OR username LIKE 'e2eseller%';")

    left_users = count("SELECT COUNT(*) FROM user WHERE username LIKE 'e2ebuyer%' OR username LIKE 'e2eseller%';")
    left_prod = count("SELECT COUNT(*) FROM product WHERE title LIKE 'E2EP10%';")
    print(f"清理结果：残留 e2e 用户={left_users} 残留 E2EP10 商品={left_prod}")
    sys.exit(0 if (left_users == 0 and left_prod == 0) else 1)


if __name__ == "__main__":
    main()
