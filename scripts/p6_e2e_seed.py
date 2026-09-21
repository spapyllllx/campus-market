#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P6 浏览器 E2E —— 数据准备脚本（scripts/p6_e2e_seed.py）。

用途：真实启动后端（8081）后运行，造 P6 验收所需的商品与用户并**保留**数据，
供 agent-browser 打开前端（5173）做真实浏览器验收。跑完不清库。

造出来的东西：
  - 卖家 p6e2e<stamp>：发布 3 件商品
      on_sale   在售（带图）—— 收藏主路径
      to_sold   在售 → 之后被改成 SOLD  —— 验证「我的收藏」保留失效条目
      to_off    在售（带图）—— 之后被改成 OFF_SHELF，验证下架条目的原因文案
      pending   待审核 —— 验证详情页 401/403 两种失败态文案
      deleted   在售 → 之后被删除 —— 验证 410 失败态文案
  - 买家 p6e2e<stamp>b：前端用它登录并发起收藏

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    python scripts/p6_e2e_seed.py            # 造数据并打印商品 ID / 账号
    python scripts/p6_e2e_seed.py --clean    # 清理全部 p6e2e 开头的测试数据

说明：
- 测试数据统一 p6e2e 前缀；
- 图片用脚本本地生成 PNG，走真实上传接口；
- 「把商品改成 ON_SALE / SOLD / OFF_SHELF」这一处直接改库（审核链路要到 P7/P8 才有）。
"""
import json
import os
import struct
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
import zlib

BASE = "http://localhost:8081/api"
PREFIX = "p6e2e"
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


def sql(statement):
    r = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "campus_market", "-e", statement],
        capture_output=True, text=True)
    if r.returncode != 0:
        print("[SQL FAIL]", (r.stderr or "").strip())
    return r.returncode == 0


def make_png(path, w=480, h=360, rgb=(120, 170, 220)):
    """本地生成一张纯色 PNG，避免依赖外部素材。"""
    raw = b"".join(b"\x00" + bytes(rgb) * w for _ in range(h))

    def chunk(tag, payload):
        body = tag + payload
        return struct.pack(">I", len(payload)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 9))
    png += chunk(b"IEND", b"")
    with open(path, "wb") as f:
        f.write(png)
    return path


def upload_image(pid, png_path, token):
    r = subprocess.run(
        ["curl", "-s", "-X", "POST", f"{BASE}/products/{pid}/images",
         "-H", f"Authorization: Bearer {token}",
         "-F", f"file=@{png_path};type=image/png"],
        capture_output=True, text=True)
    return (r.stdout or "").strip()


def do_clean():
    # 顺序：收藏 → 商品（级联清相册）→ 信誉 → 用户
    ok = sql("DELETE FROM favorite WHERE user_id IN (SELECT id FROM user WHERE username LIKE "
             f"'{PREFIX}%');"
             "DELETE FROM product_image WHERE product_id IN (SELECT id FROM product "
             f"WHERE user_id IN (SELECT id FROM user WHERE username LIKE '{PREFIX}%'));"
             "DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE "
             f"'{PREFIX}%');"
             "DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE "
             f"'{PREFIX}%');"
             f"DELETE FROM user WHERE username LIKE '{PREFIX}%';")
    print("清理 p6e2e 测试数据:", "成功" if ok else "失败")
    return 0 if ok else 1


def main():
    if "--clean" in sys.argv:
        return do_clean()

    if not os.environ.get("DB_PASSWORD"):
        print("错误：DB_PASSWORD 未设置，请先 `source scripts/dev-env.sh`")
        return 2

    stamp = str(int(time.time()))[-6:]
    seller = PREFIX + stamp
    buyer = PREFIX + stamp + "b"

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": PWD, "nickname": nickname})
        _, body = call("POST", "/auth/login", {"username": username, "password": PWD})
        return (body or {}).get("data", {}).get("token")

    seller_token = register_and_login(seller, "P6 E2E 卖家")
    buyer_token = register_and_login(buyer, "P6 E2E 买家")
    if not seller_token or not buyer_token:
        print("注册/登录失败")
        return 1

    _, body = call("GET", "/categories/tree")
    tree = (body or {}).get("data") or []
    combos = [(n["id"], (n.get("children") or [{}])[0].get("id")) for n in tree if n.get("children")]
    if not combos:
        print("分类树不足，无法造数据")
        return 1
    child_a = combos[0][1]

    def publish(title, description, price):
        payload = {"categoryId": child_a, "title": title, "description": description,
                   "price": price, "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                   "tradeLocation": "东区食堂门口"}
        _, resp = call("POST", "/products", payload, token=seller_token)
        return ((resp or {}).get("data") or {}).get("id")

    tag = "P6E2E" + stamp
    on_sale = publish(f"{tag} 九成新机械键盘", f"宿舍自提，手感很好。{tag}", 150)
    to_sold = publish(f"{tag} 稍后售出的羽毛球拍", f"已经和同学约好。{tag}", 300)
    to_off = publish(f"{tag} 稍后下架的四级词汇书", f"翻过前几页。{tag}", 40)
    pending = publish(f"{tag} 待审核的蓝牙耳机", "刚提交，还在审核中", 88)
    deleted = publish(f"{tag} 稍后删除的台灯", f"准备撤下来。{tag}", 99)
    if not all([on_sale, to_sold, to_off, pending, deleted]):
        print("发布失败:", on_sale, to_sold, to_off, pending, deleted)
        return 1

    tmp = tempfile.gettempdir()
    pngs = [make_png(os.path.join(tmp, f"p6e2e_{i}.png"), rgb=c)
            for i, c in enumerate([(129, 199, 132), (144, 202, 249)], start=1)]
    upload_image(on_sale, pngs[0], seller_token)
    upload_image(to_off, pngs[1], seller_token)

    # 造状态（审核链路要到 P7/P8 才有）。删除放在 E2E 之后由脚本/人工触发不现实，
    # 因此这里就把「待删除」那件留在在售状态，由 E2E 里的接口直接下架后删除更真实 ——
    # 但 E2E 是浏览器操作，所以改为：先在种子里删掉，E2E 只验证 410 文案。
    sql(f"UPDATE product SET status='ON_SALE', view_count=0, favorite_count=0 WHERE id IN ({on_sale},{to_sold},{to_off},{deleted});"
        f"UPDATE product SET status='OFF_SHELF' WHERE id={deleted};")
    # 走真实接口删除（在售不能直接删，所以上面先置为已下架）
    call("DELETE", f"/products/{deleted}", token=seller_token)

    print(json.dumps({
        "seller_username": seller,
        "buyer_username": buyer,
        "password": PWD,
        "keyword": tag,
        "on_sale": on_sale,
        "to_sold": to_sold,
        "to_off": to_off,
        "pending": pending,
        "deleted": deleted,
        "frontend": "http://localhost:5173/",
        "clean_cmd": "python scripts/p6_e2e_seed.py --clean",
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
