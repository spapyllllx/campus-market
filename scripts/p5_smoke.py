#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P5 商品搜索、分类筛选与商品详情 —— 联调冒烟脚本（scripts/p5_smoke.py）。

用途：真实启动后端（8081）后运行，走 HTTP 验证 P5 全链路与任务书的验收点，
跑完自动清理测试数据。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p5_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p5smoke 前缀；
- 【关键】公开市场的请求一律**不带令牌**，用匿名方式验证 —— P5 的核心承诺就是
  "游客也能浏览、搜索、看详情"，带令牌测等于没测到重点；
- 只有"制造在售/已售出等状态"这一处需要直接改库（审核链路要到 P7/P8 才有），
  通过 docker exec 执行 UPDATE，其余全部走真实 HTTP 接口。
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://localhost:8081/api"

# 项目根目录（本脚本在 scripts/ 下）
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# 禁用一切代理（本机 http_proxy 会把 localhost 也代理掉）
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

passed = 0
failed = 0


def check(cond, label, detail=None):
    global passed, failed
    mark = "PASS" if cond else "FAIL"
    if cond:
        passed += 1
    else:
        failed += 1
    print(f"[{mark}] {label}" + (f"  —— {detail}" if detail and not cond else ""))


def call(method, path, body=None, token=None, expect_http=None):
    """发 JSON 请求，返回 (http_status, parsed_body, ctype, raw)"""
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    return _send(req, method, path, expect_http)


def _send(req, method, path, expect_http):
    try:
        with opener.open(req, timeout=20) as resp:
            status = resp.status
            raw = resp.read()
            ctype = resp.headers.get("Content-Type", "")
    except urllib.error.HTTPError as e:
        status = e.code
        raw = e.read()
        ctype = ""
    text = raw.decode("utf-8", errors="replace")
    try:
        parsed = json.loads(text)
    except json.JSONDecodeError:
        parsed = None

    shown = path if len(path) <= 110 else path[:107] + "..."
    if expect_http is not None:
        check(status == expect_http,
              f"{method} {shown} HTTP={status}（预期 {expect_http}）",
              detail=None if parsed is None else parsed.get("message"))
    return status, parsed, ctype, raw


def public_get(path, expect_http=None):
    """匿名（游客）GET —— P5 公开接口必须不需要令牌"""
    return call("GET", path, token=None, expect_http=expect_http)


def q(base_path, **params):
    """拼查询串（自动做 URL 编码，中文与 % 都不会出问题）"""
    clean = {k: v for k, v in params.items() if v is not None and v != ""}
    if not clean:
        return base_path
    return base_path + "?" + urllib.parse.urlencode(clean)


def sql(statement):
    """直接改库（仅用于制造 P7/P8 才会产生的状态）"""
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "campus_market", "-e", statement],
        capture_output=True, text=True)
    if result.returncode != 0:
        print(f"[警告] SQL 执行失败（returncode={result.returncode}）：{(result.stderr or '').strip()}")
    return result.returncode == 0


def ids_of(page):
    """返回 id 集合（**有序**比较会失效，只用于"是哪几条"这类断言）"""
    return sorted(int(item["id"]) for item in (page or {}).get("records") or [])


def ids_in_order(page):
    """按接口返回顺序取 id —— 排序断言必须用这个，
    用 ids_of 会把顺序排掉，于是"排序正确"和"排序错误"都会被判成失败/通过。"""
    return [int(item["id"]) for item in (page or {}).get("records") or []]


def prices_of(page):
    return [float(item["price"]) for item in (page or {}).get("records") or []]


def main():
    admin_password = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_password:
        print("错误：CAMPUS_ADMIN_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    username = "p5smoke" + stamp
    other = username + "b"
    pwd = "Test@123456"

    # ---------------- 准备：注册 + 登录 ----------------
    call("POST", "/auth/register",
         {"username": username, "password": pwd, "nickname": "P5冒烟卖家"}, expect_http=200)
    _, body, _, _ = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
    token = (body or {}).get("data", {}).get("token")
    check(bool(token), "卖家用户注册并登录")

    call("POST", "/auth/register",
         {"username": other, "password": pwd, "nickname": "P5冒烟买家"}, expect_http=200)
    _, body, _, _ = call("POST", "/auth/login", {"username": other, "password": pwd}, expect_http=200)
    other_token = (body or {}).get("data", {}).get("token")
    check(bool(other_token), "第二个用户注册并登录（扮演其他同学）")

    _, body, _, _ = call("POST", "/auth/login",
                         {"username": os.environ.get("CAMPUS_ADMIN_USERNAME", "admin"),
                          "password": admin_password}, expect_http=200)
    admin_token = (body or {}).get("data", {}).get("token")
    check(bool(admin_token), "管理员登录")

    # ---------------- 取两个"一级分类 + 子分类"组合 ----------------
    _, body, _, _ = public_get("/categories/tree", expect_http=200)
    tree = (body or {}).get("data") or []
    combos = []
    for node in tree:
        children = node.get("children") or []
        if children:
            combos.append((node.get("id"), children[0].get("id")))
    check(len(combos) >= 2, f"从公开分类树取到 {len(combos)} 组「一级分类+子分类」")
    (parent_a, child_a), (parent_b, child_b) = combos[0], combos[1]

    # ---------------- 造 9 件商品（覆盖 6 种状态）----------------
    tag = "P5SMK" + stamp
    desc_tag = "P5DSC" + stamp

    def publish(title, description, price, category_id):
        payload = {"categoryId": category_id, "title": title, "description": description,
                   "price": price, "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                   "tradeLocation": "东区食堂门口"}
        _, resp, _, _ = call("POST", "/products", payload, token=token, expect_http=200)
        return ((resp or {}).get("data") or {}).get("id")

    on_sale_cheap = publish(f"{tag} 考研数学教材", f"附赠 {desc_tag} 一辆自行车模型", 45, child_b)
    on_sale_mid = publish(f"{tag} 机械键盘", "青轴，宿舍自提", 150, child_a)
    on_sale_exp = publish(f"{tag} 公路自行车", "车况很好，可小刀", 300, child_a)
    trading = publish(f"{tag} 二手显示器", "正在与同学交易中", 800, child_a)
    sold = publish(f"{tag} 已售出的台灯", "已经卖掉了", 60, child_a)
    pending = publish(f"{tag} 待审核的耳机", "刚提交，还没过审", 20, child_a)
    rejected = publish(f"{tag} 违规商品示例", "含违规内容被拒", 30, child_a)
    manual = publish(f"{tag} 人工复核中的商品", "Agent 拿不准", 40, child_a)
    off_shelf = publish(f"{tag} 已下架的雨伞", "卖家自己下架了", 50, child_a)
    check(all([on_sale_cheap, on_sale_mid, on_sale_exp, trading, sold, pending, rejected, manual, off_shelf]),
          "发布 9 件商品（发布即待审核）")

    # 造状态（真实审核链路在 P7/P8）。pending 保持默认的 PENDING_REVIEW 不动
    sql("UPDATE product SET status='ON_SALE' WHERE id IN (%d,%d,%d);"
        "UPDATE product SET status='TRADING' WHERE id=%d;"
        "UPDATE product SET status='SOLD' WHERE id=%d;"
        "UPDATE product SET status='REJECTED' WHERE id=%d;"
        "UPDATE product SET status='MANUAL_REVIEW' WHERE id=%d;"
        "UPDATE product SET status='OFF_SHELF' WHERE id=%d;"
        "UPDATE product SET view_count=0 WHERE id IN (%d,%d,%d,%d);"
        % (on_sale_cheap, on_sale_mid, on_sale_exp, trading, sold, rejected, manual, off_shelf,
           on_sale_cheap, on_sale_mid, on_sale_exp, trading))

    public_set = sorted([on_sale_cheap, on_sale_mid, on_sale_exp, trading])

    print("\n---- ① 公开列表：非公开商品绝不能出现（任务书风险点）----")
    _, body, _, _ = public_get(q("/products", keyword=tag, pageSize=50), expect_http=200)
    page = (body or {}).get("data") or {}
    check(ids_of(page) == public_set,
          f"匿名游客查到的公开商品恰好是「在售+交易中」那 4 件（total={page.get('total')}）",
          detail=f"实际返回 {ids_of(page)}，预期 {public_set}")
    check(page.get("total") == 4, "总数 = 4", detail=f"total={page.get('total')}")

    statuses = {item.get("status") for item in page.get("records") or []}
    check(statuses <= {"ON_SALE", "TRADING"},
          f"返回记录里没有非公开状态（实际 {sorted(statuses)}）", detail=str(statuses))
    check(all(item.get("statusLabel") for item in page.get("records") or []),
          "每条都带中文状态文案（前端不自行翻译枚举）")
    check(all(item.get("categoryName") for item in page.get("records") or []),
          "每条都带分类名（批量 IN 查询填充，不是 N+1）")
    check(all(item.get("images") == [] for item in page.get("records") or []),
          "列表不联查相册，images 为空数组（卡片只需 coverImage）")

    # 状态筛选只能收窄
    _, body, _, _ = public_get(q("/products", keyword=tag, status="ON_SALE", pageSize=50), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == sorted([on_sale_cheap, on_sale_mid, on_sale_exp]),
          "status=ON_SALE 只返回 3 件在售")
    _, body, _, _ = public_get(q("/products", keyword=tag, status="TRADING", pageSize=50), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == [trading], "status=TRADING 只返回 1 件交易中")

    print("\n---- ② 关键防线：不允许用 status 参数把非公开商品筛出来 ----")
    for illegal in ["PENDING_REVIEW", "REJECTED", "MANUAL_REVIEW", "SOLD", "OFF_SHELF", "DRAFT"]:
        status, resp, _, _ = public_get(q("/products", keyword=tag, status=illegal), expect_http=400)
        if illegal == "PENDING_REVIEW":
            check("在售" in ((resp or {}).get("message") or "") or "交易中" in ((resp or {}).get("message") or ""),
                  f"status={illegal} 被拒且提示可选项", detail=(resp or {}).get("message"))
    public_get(q("/products", sort="NOT_A_SORT"), expect_http=400)
    print("       └─ 非法排序值被拒（400）")

    print("\n---- ③ 「我的商品」不能被 /products/{id} 的通配吃成公开接口 ----")
    public_get("/products/my", expect_http=401)
    print("       └─ 匿名访问 /products/my 返回 401（SecurityConfig 里 PRIVATE_GET 必须排在 PUBLIC_GET 之前）")
    public_get("/products/my/stats", expect_http=401)
    print("       └─ 匿名访问 /products/my/stats 返回 401")
    _, body, _, _ = call("GET", "/products/my?pageSize=50", token=other_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("total") == 0,
          "买家的「我的商品」为空，没有串成公开商品池")

    print("\n---- ④ 搜索：标题 / 描述 / 通配符转义 / 空结果 ----")
    _, body, _, _ = public_get(q("/products", keyword=f"{tag} 公路"), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == [on_sale_exp], "关键词命中标题")
    _, body, _, _ = public_get(q("/products", keyword=desc_tag), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == [on_sale_cheap],
          "关键词命中描述（标题里没有这个词）")
    _, body, _, _ = public_get(q("/products", keyword="%"), expect_http=200)
    check(((body or {}).get("data") or {}).get("total") == 0,
          "搜 '%' 不会把全库匹配出来（LIKE 通配符已转义）",
          detail=f"total={((body or {}).get('data') or {}).get('total')}")
    _, body, _, _ = public_get(q("/products", keyword=tag + "绝对不存在的商品名"), expect_http=200)
    empty = (body or {}).get("data") or {}
    check(empty.get("total") == 0 and empty.get("records") == [],
          "搜不到结果时返回 200 + 空数组（前端据此显示空状态，而不是报错）")

    print("\n---- ⑤ 分类筛选（一级分类要带出子分类商品）----")
    _, body, _, _ = public_get(q("/products", keyword=tag, categoryId=child_a, pageSize=50), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == sorted([on_sale_mid, on_sale_exp, trading]),
          "按二级分类筛选")
    _, body, _, _ = public_get(q("/products", keyword=tag, categoryId=parent_a, pageSize=50), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == sorted([on_sale_mid, on_sale_exp, trading]),
          "按一级分类筛选会带出子分类下的商品（否则用户点进去永远是空列表）")
    _, body, _, _ = public_get(q("/products", keyword=tag, categoryId=child_b, pageSize=50), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == [on_sale_cheap], "换一个分类只返回该分类的商品")

    print("\n---- ⑥ 价格区间 ----")
    _, body, _, _ = public_get(
        q("/products", keyword=tag, minPrice=100, maxPrice=300, pageSize=50), expect_http=200)
    check(ids_of((body or {}).get("data") or {}) == sorted([on_sale_mid, on_sale_exp]),
          "价格区间含端点且只含区间内商品")
    public_get(q("/products", keyword=tag, minPrice=300, maxPrice=100), expect_http=400)
    print("       └─ 最低价高于最高价被拒（400）")

    print("\n---- ⑦ 排序与分页 ----")
    _, body, _, _ = public_get(q("/products", keyword=tag, sort="LATEST", pageSize=50), expect_http=200)
    check(ids_in_order((body or {}).get("data") or {}) == [trading, on_sale_exp, on_sale_mid, on_sale_cheap],
          "最新发布排序（后发布的在前）")
    _, body, _, _ = public_get(q("/products", keyword=tag, sort="PRICE_ASC", pageSize=50), expect_http=200)
    check(prices_of((body or {}).get("data") or {}) == [45.0, 150.0, 300.0, 800.0], "价格升序")
    _, body, _, _ = public_get(q("/products", keyword=tag, sort="PRICE_DESC", pageSize=50), expect_http=200)
    check(prices_of((body or {}).get("data") or {}) == [800.0, 300.0, 150.0, 45.0], "价格降序")

    sql("UPDATE product SET view_count=5 WHERE id=%d; UPDATE product SET view_count=99 WHERE id=%d;"
        "UPDATE product SET view_count=1 WHERE id=%d; UPDATE product SET view_count=7 WHERE id=%d;"
        % (on_sale_cheap, on_sale_mid, on_sale_exp, trading))
    _, body, _, _ = public_get(q("/products", keyword=tag, sort="VIEWS", pageSize=50), expect_http=200)
    check(ids_in_order((body or {}).get("data") or {}) == [on_sale_mid, trading, on_sale_cheap, on_sale_exp],
          "最多浏览排序（view_count 倒序）")

    _, body, _, _ = public_get(
        q("/products", keyword=tag, sort="PRICE_ASC", pageNum=1, pageSize=2), expect_http=200)
    p1 = (body or {}).get("data") or {}
    check(p1.get("total") == 4 and p1.get("pages") == 2 and prices_of(p1) == [45.0, 150.0],
          f"第 1 页（每页 2 条）：total={p1.get('total')}, pages={p1.get('pages')}")
    _, body, _, _ = public_get(
        q("/products", keyword=tag, sort="PRICE_ASC", pageNum=2, pageSize=2), expect_http=200)
    check(prices_of((body or {}).get("data") or {}) == [300.0, 800.0], "第 2 页是剩下两件，两页不重不漏")
    _, body, _, _ = public_get(q("/products", keyword=tag, pageSize=5000), expect_http=200)
    check(((body or {}).get("data") or {}).get("pageSize") == 100, "pageSize 超上限被截断为 100")

    print("\n---- ⑧ 详情可见性（游客可看公开商品）----")
    _, body, _, _ = public_get(f"/products/{on_sale_exp}", expect_http=200)
    vo = (body or {}).get("data") or {}
    check(vo.get("status") == "ON_SALE" and vo.get("statusLabel") == "在售", "游客能打开在售商品详情")
    check(vo.get("sellerNickname") == "P5冒烟卖家", "详情带卖家昵称", detail=vo.get("sellerNickname"))
    check(vo.get("sellerCreditScore") == 100, "详情带卖家信誉分（注册初始 100）",
          detail=vo.get("sellerCreditScore"))
    check(bool(vo.get("categoryName")) and bool(vo.get("conditionLabel")) and bool(vo.get("tradeMethodLabel")),
          "详情带分类名 / 成色 / 交易方式的中文文案")
    check(bool(vo.get("createTime")), "详情带发布时间（发布即创建，取 createTime）")
    check(vo.get("images") == [], "无图商品 images 是空数组而不是 null")
    public_get(f"/products/{trading}", expect_http=200)
    print("       └─ 交易中的商品同样公开可见（前端加「交易中」角标区分）")

    print("\n---- ⑨ 非公开商品的访问控制 ----")
    for hid, label in [(pending, "待审核"), (rejected, "审核拒绝"), (manual, "人工复核中"),
                       (off_shelf, "已下架"), (sold, "已售出")]:
        public_get(f"/products/{hid}", expect_http=401)
        call("GET", f"/products/{hid}", token=other_token, expect_http=403)
        call("GET", f"/products/{hid}", token=token, expect_http=200)
        call("GET", f"/products/{hid}", token=admin_token, expect_http=200)
        print(f"       └─ {label}：游客 401 / 他人 403 / 本人 200 / 管理员 200")
    public_get("/products/99999999", expect_http=410)
    print("       └─ 不存在的商品返回 410")
    public_get("/products/abc", expect_http=400)
    print("       └─ 路径参数非数字返回 400（没有漏成 500）")

    print("\n---- ⑩ 浏览量：只统计被别人看 ----")
    sql("UPDATE product SET view_count=0 WHERE id=%d;" % on_sale_mid)
    call("GET", f"/products/{on_sale_mid}", token=token, expect_http=200)
    call("GET", f"/products/{on_sale_mid}", token=token, expect_http=200)
    _, body, _, _ = call("GET", f"/products/{on_sale_mid}", token=token, expect_http=200)
    check(((body or {}).get("data") or {}).get("viewCount") == 0, "卖家看自己的商品不抬高浏览量")
    call("GET", f"/products/{on_sale_mid}", token=admin_token, expect_http=200)
    _, body, _, _ = call("GET", f"/products/{on_sale_mid}", token=token, expect_http=200)
    check(((body or {}).get("data") or {}).get("viewCount") == 0, "管理员查看不抬高浏览量")
    _, body, _, _ = public_get(f"/products/{on_sale_mid}", expect_http=200)
    check(((body or {}).get("data") or {}).get("viewCount") == 1, "游客访问 +1（且回显的是自增后的值）")
    call("GET", f"/products/{on_sale_mid}", token=other_token, expect_http=200)
    _, body, _, _ = call("GET", f"/products/{on_sale_mid}", token=token, expect_http=200)
    check(((body or {}).get("data") or {}).get("viewCount") == 2, "其他同学访问再 +1")

    # ---------------- 清理 ----------------
    sql("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p5smoke%');"
        "DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p5smoke%');"
        "DELETE FROM user WHERE username LIKE 'p5smoke%';")
    print("\n清理完成：冒烟用户与商品已删除")

    print(f"\n===== 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
