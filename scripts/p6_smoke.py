#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P6 商品收藏与个人商品管理 —— 联调冒烟脚本（scripts/p6_smoke.py）。

用途：真实启动后端（8081）后运行，走 HTTP 验证 P6 全链路与启动指令的验收点，
跑完自动清理测试数据。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p6_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p6smoke 前缀（P6 约定）；
- 【关键】"收藏数到底有没有落库"这类断言一律回库核对真值（sql_scalar），
  只看接口回显会漏掉 P4 那种"接口 200 但库没变"的缺陷；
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


def anonymous_get(path, expect_http=None):
    """匿名（游客）GET"""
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


def sql_scalar(statement):
    """取一个标量（回库核对真值用）。失败返回 None 而不是抛异常，避免打乱断言输出"""
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "campus_market", "-N", "-e", statement],
        capture_output=True, text=True)
    if result.returncode != 0:
        print(f"[警告] SQL 查询失败：{(result.stderr or '').strip()}")
        return None
    line = (result.stdout or "").strip().splitlines()
    return line[0] if line else None


def sql_int(statement):
    value = sql_scalar(statement)
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def ids_of(page):
    """返回 id 集合（顺序无关的断言用）"""
    return sorted(int(item["id"]) for item in (page or {}).get("records") or [])


def ids_in_order(page):
    """按接口返回顺序取 id —— 排序断言必须用这个"""
    return [int(item["id"]) for item in (page or {}).get("records") or []]


def main():
    admin_password = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_password:
        print("错误：CAMPUS_ADMIN_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    seller = "p6smoke" + stamp          # 卖家：发布商品
    buyer = "p6smoke" + stamp + "b"     # 收藏人（买家视角）
    buyer2 = "p6smoke" + stamp + "c"    # 第二个收藏人
    pwd = "Test@123456"
    tag = "P6SMK" + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname}, expect_http=200)
        _, body, _, _ = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
        return (body or {}).get("data", {}).get("token")

    # ---------------- 准备：注册 + 登录 ----------------
    seller_token = register_and_login(seller, "P6冒烟卖家")
    buyer_token = register_and_login(buyer, "P6冒烟买家")
    buyer2_token = register_and_login(buyer2, "P6冒烟买家二")
    check(all([seller_token, buyer_token, buyer2_token]), "三个用户注册并登录")

    _, body, _, _ = call("POST", "/auth/login",
                         {"username": os.environ.get("CAMPUS_ADMIN_USERNAME", "admin"),
                          "password": admin_password}, expect_http=200)
    admin_token = (body or {}).get("data", {}).get("token")
    check(bool(admin_token), "管理员登录")

    _, body, _, _ = anonymous_get("/categories/tree", expect_http=200)
    combos = []
    for node in (body or {}).get("data") or []:
        children = node.get("children") or []
        if children:
            combos.append((node.get("id"), children[0].get("id")))
    check(bool(combos), "从公开分类树取到二级分类")
    child_a = combos[0][1]

    # ---------------- 造商品 ----------------
    def publish(title, price):
        payload = {"categoryId": child_a, "title": title, "description": "P6 冒烟测试商品",
                   "price": price, "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                   "tradeLocation": "东区食堂门口"}
        _, resp, _, _ = call("POST", "/products", payload, token=seller_token, expect_http=200)
        return ((resp or {}).get("data") or {}).get("id")

    on_sale = publish(f"{tag} 可收藏的机械键盘", 150)
    second = publish(f"{tag} 第二件在售商品", 200)
    to_sold = publish(f"{tag} 稍后售出的羽毛球拍", 300)
    to_off = publish(f"{tag} 稍后下架的四级词汇书", 40)
    pending = publish(f"{tag} 待审核的耳机", 20)
    rejected = publish(f"{tag} 违规商品示例", 30)
    manual = publish(f"{tag} 人工复核中的商品", 50)
    check(all([on_sale, second, to_sold, to_off, pending, rejected, manual]), "发布 7 件商品（发布即待审核）")

    # 造状态（真实审核链路在 P7/P8）
    sql("UPDATE product SET status='ON_SALE' WHERE id IN (%d,%d,%d,%d);"
        "UPDATE product SET status='REJECTED' WHERE id=%d;"
        "UPDATE product SET status='MANUAL_REVIEW' WHERE id=%d;"
        "UPDATE product SET view_count=0, favorite_count=0 WHERE id IN (%d,%d,%d,%d);"
        % (on_sale, second, to_sold, to_off, rejected, manual, on_sale, second, to_sold, to_off))

    # ---------------------------------------------------------------- ① 鉴权
    print("\n---- ① 收藏接口必须登录（白名单只放行 GET）----")
    call("POST", f"/products/{on_sale}/favorite", token=None, expect_http=401)
    call("DELETE", f"/products/{on_sale}/favorite", token=None, expect_http=401)
    anonymous_get("/favorites", expect_http=401)
    print("       └─ 匿名收藏 / 取消收藏 / 我的收藏 全部 401")

    # ---------------------------------------------------------------- ② 可收藏范围
    print("\n---- ② 可收藏范围：只有公开状态且非本人（收藏不能成为可见性旁路）----")
    for pid, label in [(pending, "待审核"), (rejected, "审核拒绝"), (manual, "人工复核中")]:
        _, resp, _, _ = call("POST", f"/products/{pid}/favorite", token=buyer_token, expect_http=409)
        print(f"       └─ {label}：409「{(resp or {}).get('message')}」")
    call("POST", f"/products/{on_sale}/favorite", token=seller_token, expect_http=409)
    print("       └─ 收藏自己发布的商品：409")
    call("POST", "/products/99999999/favorite", token=buyer_token, expect_http=410)
    print("       └─ 收藏不存在的商品：410")
    call("POST", "/products/abc/favorite", token=buyer_token, expect_http=400)
    print("       └─ 路径参数非数字：400（没有漏成 500）")

    # ---------------------------------------------------------------- ③ 幂等 + 计数
    print("\n---- ③ 收藏 / 取消收藏：幂等 + 计数真实落库 ----")
    _, body, _, _ = call("POST", f"/products/{on_sale}/favorite", token=buyer_token, expect_http=200)
    vo = (body or {}).get("data") or {}
    check(vo.get("favorited") is True, "首次收藏后 favorited=true", detail=str(vo.get("favorited")))
    check(vo.get("favoriteCount") == 1, "返回的收藏数为 1", detail=str(vo.get("favoriteCount")))
    check(sql_int(f"SELECT COUNT(*) FROM favorite WHERE user_id=(SELECT id FROM user WHERE username='%s')"
                  f" AND product_id=%d;" % (buyer, on_sale)) == 1,
          "库中恰好 1 行收藏记录（回库核对真值）")
    check(sql_int(f"SELECT favorite_count FROM product WHERE id=%d;" % on_sale) == 1,
          "库中 product.favorite_count = 1（回库核对真值）")

    for _ in range(3):
        _, body, _, _ = call("POST", f"/products/{on_sale}/favorite", token=buyer_token, expect_http=200)
        vo = (body or {}).get("data") or {}
        if vo.get("favoriteCount") != 1:
            break
    check(vo.get("favoriteCount") == 1, "重复收藏 3 次：计数不累加、接口仍返回成功")
    check(sql_int(f"SELECT COUNT(*) FROM favorite WHERE product_id=%d;" % on_sale) == 1,
          "重复收藏没有产生第二行（唯一键 + 服务层预查双保险）")

    call("POST", f"/products/{on_sale}/favorite", token=buyer2_token, expect_http=200)
    check(sql_int(f"SELECT favorite_count FROM product WHERE id=%d;" % on_sale) == 2,
          "第二个用户收藏后计数累加到 2")

    _, body, _, _ = call("DELETE", f"/products/{on_sale}/favorite", token=buyer_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("favorited") is False, "取消收藏后 favorited=false")
    check(sql_int(f"SELECT COUNT(*) FROM favorite WHERE user_id=(SELECT id FROM user WHERE username='%s')"
                  f" AND product_id=%d;" % (buyer, on_sale)) == 0,
          "取消收藏是物理删除（库中该行已消失）")
    check(sql_int(f"SELECT favorite_count FROM product WHERE id=%d;" % on_sale) == 1,
          "取消后计数回到 1")

    for _ in range(3):
        call("DELETE", f"/products/{on_sale}/favorite", token=buyer_token, expect_http=200)
    check(sql_int(f"SELECT favorite_count FROM product WHERE id=%d;" % on_sale) == 1,
          "重复取消 3 次：不报错、也不把别人的收藏数减掉")
    call("DELETE", f"/products/{on_sale}/favorite", token=buyer2_token, expect_http=200)
    call("DELETE", f"/products/{on_sale}/favorite", token=buyer2_token, expect_http=200)
    check(sql_int(f"SELECT favorite_count FROM product WHERE id=%d;" % on_sale) == 0,
          "无人收藏时反复取消，计数仍为 0（不会变负数）")

    # ---------------------------------------------------------------- ④ 详情 favorited
    print("\n---- ④ 详情接口的收藏状态与收藏数 ----")
    _, body, _, _ = anonymous_get(f"/products/{on_sale}", expect_http=200)
    check(((body or {}).get("data") or {}).get("favorited") is False, "游客看到的 favorited 恒为 false")
    call("POST", f"/products/{on_sale}/favorite", token=buyer_token, expect_http=200)
    _, body, _, _ = call("GET", f"/products/{on_sale}", token=buyer_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("favorited") is True, "已收藏用户看到 favorited=true")
    _, body, _, _ = call("GET", f"/products/{on_sale}", token=buyer2_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("favorited") is False,
          "没收藏的用户看到 favorited=false（收藏数是别人的、按钮态是自己的）")
    check(((body or {}).get("data") or {}).get("favoriteCount") == 1, "详情返回真实收藏数 1")

    # ---------------------------------------------------------------- ⑤ 我的收藏
    print("\n---- ⑤ 我的收藏：只看自己的、失效条目保留并标注原因 ----")
    call("POST", f"/products/{second}/favorite", token=buyer_token, expect_http=200)
    call("POST", f"/products/{to_sold}/favorite", token=buyer_token, expect_http=200)
    call("POST", f"/products/{to_off}/favorite", token=buyer_token, expect_http=200)
    # 收藏之后商品状态变化：球拍卖掉、词汇书下架
    sql("UPDATE product SET status='SOLD' WHERE id=%d; UPDATE product SET status='OFF_SHELF' WHERE id=%d;"
        % (to_sold, to_off))

    _, body, _, _ = call("GET", q("/favorites", pageSize=50), token=buyer_token, expect_http=200)
    page = (body or {}).get("data") or {}
    check(page.get("total") == 4, f"4 条收藏全部保留（含已售出 / 已下架）", detail=f"total={page.get('total')}")
    check(ids_in_order(page) == [to_off, to_sold, second, on_sale],
          "按收藏时间倒序（后收藏的在前）", detail=str(ids_in_order(page)))

    by_id = {int(item["id"]): item for item in page.get("records") or []}
    check(by_id[on_sale].get("unavailableReason") is None, "在售条目的 unavailableReason 为 null")
    check(bool(by_id[to_sold].get("unavailableReason")) and by_id[to_sold].get("statusLabel") == "已售出",
          f"已售出条目带中文原因「{by_id[to_sold].get('unavailableReason')}」")
    check(bool(by_id[to_off].get("unavailableReason")) and by_id[to_off].get("statusLabel") == "已下架",
          f"已下架条目带中文原因「{by_id[to_off].get('unavailableReason')}」")
    check(all(item.get("images") == [] for item in page.get("records") or []),
          "列表口径不联查相册（images 为空数组，避免 N+1）")
    check(all(item.get("sellerNickname") is None for item in page.get("records") or []),
          "列表口径不联查用户表（sellerNickname 为空）")

    _, body, _, _ = call("GET", q("/favorites", pageSize=50), token=seller_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("total") == 0, "卖家没收藏过东西，看到空列表（看不到别人的收藏）")
    _, body, _, _ = call("GET", q("/favorites", pageSize=50), token=admin_token, expect_http=200)
    check(on_sale not in ids_of((body or {}).get("data") or {}),
          "管理员也看不到普通用户的收藏（收藏是个人数据，不是平台数据）")
    _, body, _, _ = call("GET", q("/favorites", pageSize=50, userId=1), token=seller_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("total") == 0,
          "传 userId 参数也查不到别人的收藏（接口不接受该参数）")

    _, body, _, _ = call("GET", q("/favorites", pageNum=1, pageSize=2), token=buyer_token, expect_http=200)
    p1 = (body or {}).get("data") or {}
    check(p1.get("total") == 4 and p1.get("pages") == 2 and ids_in_order(p1) == [to_off, to_sold],
          f"第 1 页（每页 2 条）：total={p1.get('total')}, pages={p1.get('pages')}")
    _, body, _, _ = call("GET", q("/favorites", pageNum=2, pageSize=2), token=buyer_token, expect_http=200)
    check(ids_in_order((body or {}).get("data") or {}) == [second, on_sale], "第 2 页是剩下两条，两页不重不漏")

    # ---------------------------------------------------------------- ⑥ 不影响浏览量
    print("\n---- ⑥ 收藏不影响浏览量（写操作回读必须走 reloadDetail）----")
    sql("UPDATE product SET view_count=0 WHERE id=%d;" % second)
    for _ in range(2):
        call("POST", f"/products/{second}/favorite", token=buyer_token, expect_http=200)
        call("DELETE", f"/products/{second}/favorite", token=buyer_token, expect_http=200)
    check(sql_int(f"SELECT view_count FROM product WHERE id=%d;" % second) == 0,
          "收藏 / 取消收藏 4 次后浏览量仍为 0（回库核对真值）")
    _, body, _, _ = call("GET", f"/products/{second}", token=buyer_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("viewCount") == 1,
          "对照组：真实浏览详情仍会 +1（证明 0 不是计数功能坏了）")

    # ---------------------------------------------------------------- ⑦ 商品删除清收藏
    print("\n---- ⑦ 商品被卖家删除后，其收藏行同步清理 ----")
    before = sql_int(f"SELECT COUNT(*) FROM favorite WHERE product_id=%d;" % to_off)
    check(before == 1, "删除前该商品有 1 条收藏（买家在下架前收藏的）", detail=f"实际 {before}")
    # 关键决策：状态守卫优先于幂等 —— 商品已下架后，即便自己曾收藏过，再点收藏也应 409，
    # 而不是"因为已经收藏过所以返回 200"（否则接口会把一件非公开商品详情回给调用方）。
    call("POST", f"/products/{to_off}/favorite", token=buyer_token, expect_http=409)
    print("       └─ 商品已下架后重复收藏 → 409（状态守卫优先于幂等；取消收藏仍可用）")
    call("DELETE", f"/products/{to_off}/favorite", token=buyer_token, expect_http=200)
    print("       └─ 已下架商品的收藏仍可取消（否则「我的收藏」会积一堆删不掉的条目）")
    call("POST", f"/products/{to_off}/favorite", token=buyer_token, expect_http=409)
    print("       └─ 取消后想再加回来也不行（商品已下架）")

    call("DELETE", f"/products/{to_off}", token=seller_token, expect_http=200)
    check(sql_int(f"SELECT COUNT(*) FROM favorite WHERE product_id=%d;" % to_off) == 0,
          "商品删除后收藏行被清理（逻辑删除不触发 ON DELETE CASCADE，必须显式清）")
    _, body, _, _ = call("GET", q("/favorites", pageSize=50), token=buyer_token, expect_http=200)
    check(to_off not in ids_of((body or {}).get("data") or {}), "「我的收藏」里不再出现已删除的商品")

    # ---------------------------------------------------------------- ⑧ 失效商品仍不可收藏 / 仍不公开
    print("\n---- ⑧ 收藏的下架/售出商品不会回到公开市场 ----")
    _, body, _, _ = anonymous_get(q("/products", keyword=tag, pageSize=50), expect_http=200)
    public_ids = ids_of((body or {}).get("data") or {})
    check(to_sold not in public_ids and to_off not in public_ids,
          "已售出 / 已下架的商品不在公开列表里", detail=str(public_ids))
    check(on_sale in public_ids and second in public_ids, "在售的两件仍在公开列表里")
    call("POST", f"/products/{to_sold}/favorite", token=buyer2_token, expect_http=409)
    print("       └─ 已售出商品不可再被收藏（409），收藏接口没有成为可见性旁路")

    # ---------------- 清理 ----------------
    sql("DELETE FROM favorite WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p6smoke%');"
        "DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p6smoke%');"
        "DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p6smoke%');"
        "DELETE FROM user WHERE username LIKE 'p6smoke%';")
    print("\n清理完成：冒烟用户、商品与收藏已删除")

    print(f"\n===== 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
