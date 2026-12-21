#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
演示数据准备脚本（scripts/demo_seed.py）。

用途：造 13 件「真实感」校园二手商品，每件带一张与商品内容匹配的真实照片
（AI 预先生成在 scripts/demo_images/<NN>/ 下），供前端商品广场做视觉演示。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    python scripts/demo_seed.py            # 造数据并打印商品 ID
    python scripts/demo_seed.py --want-only  # 只补求购演示帖（不动已有出售商品）
    python scripts/demo_seed.py --clean    # 清理全部 demoseed 开头的测试数据（含求购帖）

说明：
- 测试数据统一 demoseed 前缀，不污染 p5_e2e_seed 的数据；
- 照片走真实上传接口（POST /products/{id}/images）；
- 与 p5_e2e_seed 一样，只有「把商品改成 ON_SALE / TRADING」这一处直接改库
  （审核链路属于 P7/P8，演示数据不重复走 AI 审核）。
"""
import glob
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8081/api"
PREFIX = "demoseed"
PWD = "Test@123456"
IMG_ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "demo_images")

# (一级分类名, 二级分类名, 标题, 描述, 现价, 原价, 图片目录, 状态, 浏览量)
PRODUCTS = [
    ("图书教材", "考研考公", "考研数学复习全书（九成新，含手写笔记）",
     "只翻过前几章，重点章节有少量铅笔笔记，不影响使用。考研人快接手！",
     45, 68, "01", "ON_SALE", 12),
    ("电子数码", "数码配件", "机械键盘 87键 青轴（白光）",
     "宿舍自提，手感很好，键帽无打油，附送拔键器。",
     150, 219, "02", "ON_SALE", 35),
    ("电子数码", "数码配件", "24寸 IPS 显示器（毕业出，无坏点）",
     "毕业清仓，屏幕无坏点无亮斑，带原装支架和电源线，适合宿舍外接笔记本。",
     300, 499, "03", "ON_SALE", 58),
    ("代步出行", "自行车", "公路自行车 9成新（碟刹，送车锁）",
     "骑了一年，车况很好，碟刹灵敏，送一把密码锁。毕业着急出。",
     850, 1999, "04", "ON_SALE", 96),
    ("电子数码", "耳机音响", "真无线蓝牙耳机（含充电盒）",
     "用了几个月，音质在线，充电盒无破损，附送两对备用耳帽。",
     120, 199, "05", "ON_SALE", 41),
    ("家居家电", "小家电", "LED 护眼台灯（三档调光）",
     "宿舍神器，三档亮度可调，灯珠无频闪，考研自习必备。",
     35, 79, "06", "ON_SALE", 23),
    ("家居家电", "宿舍装饰", "多肉绿植盆栽（含陶瓷盆）",
     "桌面装饰好物，好养活，带陶瓷盆和托盘，毕业带不走低价出。",
     12, 25, "07", "ON_SALE", 8),
    ("电子数码", "相机摄影", "50mm 定焦镜头（佳能卡口）",
     "成像锐利，镜片无霉无划痕，前后盖齐全，适合入门扫街人像。",
     600, 1250, "08", "ON_SALE", 67),
    ("其他闲置", "其他", "民谣木吉他 41寸（送琴包）",
     "初学入门够用，音准没问题，附送琴包和变调夹，毕业带不走。",
     380, 680, "09", "ON_SALE", 44),
    ("家居家电", "小家电", "宿舍小冰箱 50L（静音省电）",
     "夏天放饮料面膜神器，运行很安静，制冷正常，宿舍自提。",
     260, 449, "10", "ON_SALE", 31),
    ("电子数码", "平板电纸书", "电子书阅读器 6寸墨水屏",
     "护眼不伤眼，存了几十本考研资料，附送保护套，出给爱读书的同学。",
     220, 499, "11", "ON_SALE", 27),
    ("运动户外", "球类器材", "室外篮球（耐磨 7号球）",
     "打过一学期室外场，耐磨皮面，气足弹性好，球面有些使用痕迹不影响。",
     40, 89, "12", "TRADING", 19),
    ("代步出行", "电动车", "电动车 60V（9成新，含充电器）",
     "续航 40 公里左右，车况很好，含充电器和置物筐，毕业急出可小刀。",
     1600, 2999, "13", "ON_SALE", 120),
]


def call(method, path, body=None, token=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=20) as resp:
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


def upload_image(pid, image_path, token):
    ext = "png" if image_path.lower().endswith(".png") else "jpeg"
    mime = f"image/{ext}"
    r = subprocess.run(
        ["curl", "-s", "-X", "POST", f"{BASE}/products/{pid}/images",
         "-H", f"Authorization: Bearer {token}",
         "-F", f"file=@{image_path};type={mime}"],
        capture_output=True, text=True)
    return (r.stdout or "").strip()


def find_category(tree, parent_name, child_name):
    """按名称在分类树里找二级分类 id（对 id 变化健壮）。"""
    for node in tree:
        if node.get("name") == parent_name:
            for child in node.get("children") or []:
                if child.get("name") == child_name:
                    return child["id"]
            # 兜底：一级分类下没有精确匹配时取第一个子级
            kids = node.get("children") or []
            if kids:
                return kids[0]["id"]
            return node["id"]
    return None


def first_image(subdir):
    files = sorted(glob.glob(os.path.join(IMG_ROOT, subdir, "*.png"))
                   + glob.glob(os.path.join(IMG_ROOT, subdir, "*.jpg"))
                   + glob.glob(os.path.join(IMG_ROOT, subdir, "*.jpeg")))
    return files[0] if files else None


# 求购演示帖（迭代十四 product_type=WANT）：把"需求"这一面也铺上数据，
# 否则 /market?type=WANT 永远是空态，演示时没东西可点。
# 字段：(一级分类, 二级分类, 标题, 描述, 预算, 图片目录或 None, 浏览量)
# 偶数条故意不给图 —— 用来演示列表的「求购需求 · 暂无图片」占位图兜底。
WANTS = [
    ("电子数码", "数码配件", "求购 24 寸二手显示器（预算 300）",
     "想收一台 24 寸显示器接笔记本，屏幕无坏点无亮斑即可，可到宿舍看货。", 300, "03", 18),
    ("图书教材", "考研考公", "求购考研数学复习全书（带笔记更好）",
     "准备二战，收一本九成新的复习全书，有手写笔记的优先，价格好商量。", 40, None, 9),
    ("代步出行", "自行车", "求购二手自行车（能正常骑就行）",
     "宿舍到教学楼有点远，收一辆能正常骑的车，预算 200 左右，可自提。", 200, "04", 25),
    ("家居家电", "小家电", "求购宿舍用小电风扇（要静音）",
     "宿舍没空调，收一台小风扇，静音一点更好，预算 60。", 60, None, 12),
]


def do_clean():
    ok = sql("DELETE FROM product_image WHERE product_id IN (SELECT id FROM product "
             f"WHERE user_id IN (SELECT id FROM user WHERE username LIKE '{PREFIX}%'));"
             "DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE "
             f"'{PREFIX}%');"
             "DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE "
             f"'{PREFIX}%');"
             f"DELETE FROM user WHERE username LIKE '{PREFIX}%';")
    print("清理 demoseed 测试数据:", "成功" if ok else "失败")
    return 0 if ok else 1


def seed_wants(tree, token, seller):
    """只铺求购帖（不动已有出售商品）：python scripts/demo_seed.py --want-only

    为什么单独一个开关：出售演示数据可能已经在库里，再跑一遍默认流程会重复发 13 件商品；
    这里只补"需求"这一面，失败也不影响既有数据。
    """
    created = []
    for parent_name, child_name, title, desc, budget, img_dir, views in WANTS:
        category_id = find_category(tree, parent_name, child_name)
        if not category_id:
            print(f"[跳过] 找不到分类 {parent_name}/{child_name}：{title}")
            continue
        payload = {"type": "WANT", "categoryId": category_id, "title": title,
                   "description": desc, "price": budget,
                   "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                   "tradeLocation": "东区食堂门口"}
        _, resp = call("POST", "/products", payload, token=token)
        pid = ((resp or {}).get("data") or {}).get("id")
        if not pid:
            print(f"[发布失败] {title}: {resp}")
            continue
        # 求购帖本身能过审（规则引擎已对 WANT 豁免"无图"与"标题词块"两条），
        # 但演示数据仍直接改库置 ON_SALE：与出售演示数据同一套口径，
        # 不受审核规则调参影响（否则改一次阈值演示数据就全掉出广场）。
        sql(f"UPDATE product SET status='ON_SALE', view_count={views} WHERE id={pid};")
        if img_dir:
            image = first_image(img_dir)
            if image:
                upload_image(pid, image, token)
        created.append({"id": pid, "title": title, "budget": budget,
                        "image": bool(img_dir), "status": "ON_SALE"})

    print(json.dumps({
        "want_seller_username": seller,
        "want_seller_password": PWD,
        "created_count": len(created),
        "wants": created,
        "frontend": "http://localhost:5173/market?type=WANT",
        "clean_cmd": "python scripts/demo_seed.py --clean",
    }, ensure_ascii=False, indent=2))
    return 0 if len(created) == len(WANTS) else 1


def main():
    if "--clean" in sys.argv:
        return do_clean()

    if not os.environ.get("DB_PASSWORD"):
        print("错误：DB_PASSWORD 未设置，请先 `source scripts/dev-env.sh`")
        return 2

    stamp = str(int(time.time()))[-6:]
    want_only = "--want-only" in sys.argv
    seller = PREFIX + stamp
    login = {"username": seller, "password": PWD}

    call("POST", "/auth/register",
         {"username": seller, "password": PWD,
          "nickname": "校园演示需求方" if want_only else "校园演示卖家"})
    _, body = call("POST", "/auth/login", login)
    token = (body or {}).get("data", {}).get("token")
    if not token:
        print("登录失败:", body)
        return 1

    _, body = call("GET", "/categories/tree")
    tree = (body or {}).get("data") or []

    if want_only:
        return seed_wants(tree, token, seller)

    created = []
    for parent_name, child_name, title, desc, price, original, img_dir, status, views in PRODUCTS:
        category_id = find_category(tree, parent_name, child_name)
        if not category_id:
            print(f"[跳过] 找不到分类 {parent_name}/{child_name}：{title}")
            continue
        payload = {"categoryId": category_id, "title": title, "description": desc,
                   "price": price, "originalPrice": original,
                   "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                   "tradeLocation": "东区食堂门口"}
        _, resp = call("POST", "/products", payload, token=token)
        pid = ((resp or {}).get("data") or {}).get("id")
        if not pid:
            print(f"[发布失败] {title}: {resp}")
            continue

        image = first_image(img_dir)
        if image:
            out = upload_image(pid, image, token)
            if '"code":0' not in out.replace(" ", "") and '"code": 0' not in out:
                print(f"[图片上传失败] {title}: {out[:120]}")

        sql(f"UPDATE product SET status='{status}', view_count={views} WHERE id={pid};")
        created.append({"id": pid, "title": title, "status": status, "price": price})

    print(json.dumps({
        "seller_username": seller,
        "seller_password": PWD,
        "created_count": len(created),
        "products": created,
        "frontend": "http://localhost:5173/",
        "clean_cmd": "python scripts/demo_seed.py --clean",
    }, ensure_ascii=False, indent=2))
    return 0 if len(created) == len(PRODUCTS) else 1


if __name__ == "__main__":
    sys.exit(main())
