#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P13 交易评价 —— 浏览器 E2E 数据清理（scripts/e2e_p13/cleanup.py）。

删除 seed.py 造出的 e2e 测试数据（用户 e2etp13buyer% / e2etp13seller% / e2etp13fresh%、商品 E2EP13%，
以及其交易 / 会话 / 消息 / 评价 / 信誉行）。

⚠️ `review` 对 `trade` / `product` / `user` **都没有 CASCADE** → 必须先删 `review`，
再删 `trade` / `conversation` / `message`，最后删 `product` / `user`（P13 开工指令 §六 第 10 条）。

用法（项目根目录）：
    source scripts/dev-env.sh
    python scripts/e2e_p13/cleanup.py
"""
import os
import subprocess
import sys

TAG = "E2EP13%"
USER_LIKE = ("username LIKE 'e2etp13buyer%' OR username LIKE 'e2etp13seller%' "
             "OR username LIKE 'e2etp13fresh%'")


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

    # 顺序：评价 → 交易 / 消息 / 会话 → 商品 → 信誉 → 用户（外键安全顺序）
    mysql(f"DELETE FROM review WHERE trade_id IN (SELECT id FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE {USER_LIKE}) OR seller_id IN (SELECT id FROM user WHERE {USER_LIKE}));")
    mysql(f"DELETE FROM trade WHERE buyer_id IN (SELECT id FROM user WHERE {USER_LIKE}) "
          f"OR seller_id IN (SELECT id FROM user WHERE {USER_LIKE});")
    mysql("DELETE FROM message WHERE conversation_id IN "
          f"(SELECT c.id FROM conversation c JOIN user u ON c.buyer_id=u.id OR c.seller_id=u.id WHERE u.{USER_LIKE});")
    mysql(f"DELETE FROM conversation WHERE buyer_id IN (SELECT id FROM user WHERE {USER_LIKE}) "
          f"OR seller_id IN (SELECT id FROM user WHERE {USER_LIKE});")
    mysql(f"DELETE FROM product_image WHERE product_id IN (SELECT id FROM product WHERE title LIKE '{TAG}');")
    mysql(f"DELETE FROM product_audit WHERE product_id IN (SELECT id FROM product WHERE title LIKE '{TAG}');")
    mysql(f"DELETE FROM product WHERE title LIKE '{TAG}';")
    mysql(f"DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE {USER_LIKE});")
    mysql(f"DELETE FROM user WHERE {USER_LIKE};")

    left_users = count(f"SELECT COUNT(*) FROM user WHERE {USER_LIKE};")
    left_prod = count(f"SELECT COUNT(*) FROM product WHERE title LIKE '{TAG}';")
    left_review = count(
        f"SELECT COUNT(*) FROM review r JOIN trade t ON r.trade_id=t.id "
        f"JOIN user u ON t.buyer_id=u.id OR t.seller_id=u.id WHERE u.{USER_LIKE};")
    left_trade = count(
        f"SELECT COUNT(*) FROM trade t JOIN user u ON t.buyer_id=u.id OR t.seller_id=u.id WHERE u.{USER_LIKE};")
    print(f"清理结果：残留 e2e 用户={left_users} 残留 {TAG} 商品={left_prod} "
          f"残留评价={left_review} 残留交易={left_trade}")
    sys.exit(0 if (left_users == 0 and left_prod == 0 and left_review == 0 and left_trade == 0) else 1)


if __name__ == "__main__":
    main()
