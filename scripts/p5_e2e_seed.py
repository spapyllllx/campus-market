#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P5 浏览器 E2E —— 数据准备脚本（scripts/p5_e2e_seed.py）。

用途：真实启动后端（8081）后运行，造 2 件「在售（带图）」+ 1 件「待审核」商品并
**保留**数据，供 agent-browser 打开前端（5173）做人工/自动化验收。跑完不清库。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    python scripts/p5_e2e_seed.py            # 造数据并打印商品 ID
    python scripts/p5_e2e_seed.py --clean    # 清理全部 p5e2e 开头的测试数据

说明：
- 测试数据统一 p5e2e 前缀；
- 图片用脚本本地生成 PNG（无需外部素材），走真实上传接口；
- 只有「把商品改成 ON_SALE」这一处直接改库（审核链路要到 P7/P8 才有）。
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
PREFIX = "p5e2e"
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
    ok = sql("DELETE FROM product_image WHERE product_id IN (SELECT id FROM product "
             f"WHERE user_id IN (SELECT id FROM user WHERE username LIKE '{PREFIX}%'));"
             "DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE "
             f"'{PREFIX}%');"
             "DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE "
             f"'{PREFIX}%');"
             f"DELETE FROM user WHERE username LIKE '{PREFIX}%';")
    print("清理 p5e2e 测试数据:", "成功" if ok else "失败")
    return 0 if ok else 1


def main():
    if "--clean" in sys.argv:
        return do_clean()

    if not os.environ.get("DB_PASSWORD"):
        print("错误：DB_PASSWORD 未设置，请先 `source scripts/dev-env.sh`")
        return 2

    stamp = str(int(time.time()))[-6:]
    seller = PREFIX + stamp
    login = {"username": seller, "password": PWD}

    call("POST", "/auth/register",
         {"username": seller, "password": PWD, "nickname": "P5 E2E 卖家"})
    _, body = call("POST", "/auth/login", login)
    token = (body or {}).get("data", {}).get("token")
    if not token:
        print("登录失败:", body)
        return 1

    _, body = call("GET", "/categories/tree")
    tree = (body or {}).get("data") or []
    combos = [(n["id"], (n.get("children") or [{}])[0].get("id")) for n in tree if n.get("children")]
    if len(combos) < 2:
        print("分类树不足，无法造数据")
        return 1
    (parent_a, child_a), (parent_b, child_b) = combos[0], combos[1]

    def publish(title, description, price, category_id):
        payload = {"categoryId": category_id, "title": title, "description": description,
                   "price": price, "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                   "tradeLocation": "东区食堂门口"}
        _, resp = call("POST", "/products", payload, token=token)
        return ((resp or {}).get("data") or {}).get("id")

    tag = "P5E2E" + stamp

    # 9 件批量在售（价格 500~508）：只为把公开列表总数顶到 13。
    # 前端 ProductMarket 的 pageSize 固定 12 且不从 URL 读，无法调小，
    # 所以"分页"这一验收点只有把数据造到超过一页才能真正验证。
    # 先创建 → 它们的 id 最小 → 在 LATEST 排序里排最后，不干扰"首条"断言。
    bulk = [publish(f"{tag} 批量商品{i}", f"用于验证分页的第 {i} 件。{tag}", 500 + i, child_a)
            for i in range(9)]
    # 3 件主测在售：价格 45 / 150 / 300，浏览量 1 / 5 / 12，跨 2 个一级分类
    p1 = publish(f"{tag} 考研数学复习全书（九成新）", f"只翻过前几章，笔记很少。{tag}", 45, child_b)
    p2 = publish(f"{tag} 机械键盘 87 键青轴", f"宿舍自提，手感很好。{tag}", 150, child_a)
    p3 = publish(f"{tag} 显示器 24 寸 IPS", f"毕业出，无坏点。{tag}", 300, child_b)
    # 1 件交易中：属公开状态，应出现在列表且带「交易中」角标；id 最大 → LATEST 首条
    p4 = publish(f"{tag} 交易中的自行车", f"已和同学约好面交。{tag}", 200, child_a)
    # 1 件待审核：非公开 —— 任何公开列表都不应出现；仅本人/管理员可见详情
    p5 = publish(f"{tag} 待审核的蓝牙耳机", "刚提交，还在审核中", 88, child_a)
    # 1 件已售出：非公开 —— 不应混入公开列表（验证「已售出」与在售区分）
    p6 = publish(f"{tag} 已售出的台灯", f"已经卖出，请勿拍。{tag}", 99, child_b)
    if not all(bulk) or not all([p1, p2, p3, p4, p5, p6]):
        print("发布失败:", bulk, p1, p2, p3, p4, p5, p6)
        return 1

    # 为【全部】商品上传一张柔和色封面，避免公开列表出现大片"暂无图片"占位，
    # 让前端瀑布流验收有真实视觉内容（演示用纯色块；真实数据由用户上传照片）。
    pastels = [
        (233, 150, 122), (129, 199, 132), (144, 202, 249), (244, 162, 97), (161, 194, 250),
        (174, 213, 173), (255, 206, 210), (186, 225, 215), (253, 235, 208), (199, 206, 234),
        (224, 187, 228), (255, 218, 193), (178, 223, 219), (200, 182, 255), (255, 195, 195),
    ]
    all_pids = bulk + [p1, p2, p3, p4, p5, p6]
    tmp = tempfile.gettempdir()
    for i, pid in enumerate(all_pids):
        if not pid:
            continue
        rgb = pastels[i % len(pastels)]
        png = make_png(os.path.join(tmp, f"p5e2e_{pid}.png"), w=600, h=760, rgb=rgb)
        upload_image(pid, png, token)

    # 浏览量直接改库设定：公开详情接口只做 +1 原子自增，无法一次设定到指定值
    sql("UPDATE product SET status='ON_SALE', view_count=0 WHERE id IN (%s);"
        % ",".join(str(x) for x in bulk))
    sql(f"UPDATE product SET status='ON_SALE', view_count=1  WHERE id={p1};")
    sql(f"UPDATE product SET status='ON_SALE', view_count=5  WHERE id={p2};")
    sql(f"UPDATE product SET status='ON_SALE', view_count=12 WHERE id={p3};")
    sql(f"UPDATE product SET status='TRADING', view_count=3  WHERE id={p4};")
    sql(f"UPDATE product SET status='SOLD',    view_count=7  WHERE id={p6};")

    print(json.dumps({
        "seller_username": seller,
        "seller_password": PWD,
        "keyword": tag,
        "category_parents": {"parent_a": parent_a, "parent_b": parent_b},
        "bulk_ids": bulk,
        "on_sale": {"p1": {"id": p1, "price": 45, "views": 1},
                    "p2": {"id": p2, "price": 150, "views": 5},
                    "p3": {"id": p3, "price": 300, "views": 12}},
        "trading": {"id": p4, "price": 200, "views": 3},
        "pending": {"id": p5},
        "sold": {"id": p6},
        "public_total_expected": 13,
        "page_size": 12,
        "expect": {
            "latest_first_price": 200,
            "latest_first_is_trading": True,
            "price_asc_first": 45,
            "price_desc_first": 508,
            "views_first": 300,
            "cate_parent_b_total": 2,
            "price_100_250_total": 2,
        },
        "frontend": "http://localhost:5173/",
        "clean_cmd": "python scripts/p5_e2e_seed.py --clean",
    }, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
