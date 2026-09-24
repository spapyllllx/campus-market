#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P16 全链路联调 —— 场景1 浏览器 E2E 数据清理（scripts/e2e_p16/cleanup.py）。

按外键顺序物理删除本次 E2E 造的全部数据（前缀 e2etp16buyer* / e2etp16seller*）：
    review → trade → message → conversation → product_audit → agent_audit_log
    → product → user_credit → user

清理后回读计数，全 0 才算干净（判"库脏"用前缀计数，不数全表）。

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p16/cleanup.py
"""
import os
import subprocess
import sys

PREFIXES = ["e2etp16buyer%", "e2etp16seller%"]


def mysql(statement):
    r = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}",
         "--default-character-set=utf8mb4", "campus_market", "-N", "-e", statement],
        capture_output=True)
    if r.returncode != 0:
        print("  [SQL 失败]", (r.stderr or b"").decode("utf-8", errors="replace").strip())
    return (r.stdout or b"").decode("utf-8", errors="replace").strip()


def count(table, where):
    out = mysql(f"SELECT COUNT(*) FROM {table} WHERE {where};")
    try:
        return int(out.splitlines()[-1])
    except (ValueError, IndexError):
        return -1


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：请先 source scripts/dev-env.sh")
        sys.exit(2)

    cond = " OR ".join(f"username LIKE '{p}'" for p in PREFIXES)
    ids = f"(SELECT id FROM user WHERE {cond})"

    print("== 清理 P16 场景1 E2E 数据 ==")
    mysql(f"DELETE FROM review WHERE reviewer_id IN {ids} OR reviewee_id IN {ids};")
    mysql(f"DELETE FROM trade WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM message WHERE conversation_id IN "
          f"(SELECT id FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids});")
    mysql(f"DELETE FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM product_audit WHERE user_id IN {ids};")
    mysql(f"DELETE FROM agent_audit_log WHERE product_id IN (SELECT id FROM product WHERE user_id IN {ids});")
    mysql(f"DELETE FROM product WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user_credit WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user WHERE {cond};")

    leftovers = {
        "user": count("user", cond),
        "user_credit": count("user_credit", f"user_id IN {ids}"),
        "product": count("product", f"user_id IN {ids}"),
        "product_audit": count("product_audit", f"user_id IN {ids}"),
        "trade": count("trade", f"buyer_id IN {ids} OR seller_id IN {ids}"),
        "review": count("review", f"reviewer_id IN {ids} OR reviewee_id IN {ids}"),
    }
    for table, n in leftovers.items():
        flag = "OK" if n == 0 else "残留"
        print(f"  {table:<12} 剩余 {n}  [{flag}]")

    if any(n != 0 for n in leftovers.values()):
        print("[警告] 仍有残留，请检查上面的清理语句")
        sys.exit(1)
    print("清理完成：P16 场景1 E2E 数据全部归零")


if __name__ == "__main__":
    main()
