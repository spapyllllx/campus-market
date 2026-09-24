#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P4 商品发布、编辑、删除与图片 —— 联调冒烟脚本（scripts/p4_smoke.py）。

用途：真实启动后端（8081）后运行，走 HTTP 验证 P4 全链路与四条硬性验收项，
跑完自动清理测试数据与上传的图片文件。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p4_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p4smoke 前缀；
- 只有"制造在售状态"这一处需要直接改库（审核链路要到 P7/P8 才有），
  通过 docker exec 执行 UPDATE，其余全部走真实 HTTP 接口。
"""
import base64
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8081/api"

# 项目根目录（本脚本在 scripts/ 下）
ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
# 后端以 backend/ 为工作目录启动，因此上传目录落在 backend/uploads
UPLOAD_ROOT = os.path.join(ROOT, "backend", "uploads")

# 禁用一切代理
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

# 一张真实的 1x1 透明 PNG
PNG_1X1 = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg=="
)

passed = 0
failed = 0
uploaded_urls = []


def check(cond, label, detail=None):
    global passed, failed
    mark = "PASS" if cond else "FAIL"
    if cond:
        passed += 1
    else:
        failed += 1
    print(f"[{mark}] {label}" + (f"  —— {detail}" if detail and not cond else ""))


def call(method, path, body=None, token=None, expect_http=None, raw_url=None):
    """发 JSON 请求，返回 (http_status, parsed_body_or_None)"""
    url = raw_url or (BASE + path)
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    return _send(req, method, path, expect_http)


def call_multipart(path, token, filename, content_type, data, expect_http=None):
    """发 multipart/form-data 请求（urllib 没有内置支持，手工拼 boundary）"""
    url = BASE + path
    boundary = "----p4smoke" + str(int(time.time() * 1000))
    parts = [
        ("--" + boundary).encode(),
        f'Content-Disposition: form-data; name="file"; filename="{filename}"'.encode(),
        f"Content-Type: {content_type}".encode(),
        b"",
        data,
        ("--" + boundary + "--").encode(),
        b"",
    ]
    payload = b"\r\n".join(parts)
    req = urllib.request.Request(url, data=payload, method="POST")
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    return _send(req, "POST", path, expect_http)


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
    if expect_http is not None:
        check(status == expect_http,
              f"{method} {path} HTTP={status}（预期 {expect_http}）",
              detail=None if parsed is None else parsed.get("message"))
    return status, parsed, ctype, raw


def sql(statement):
    """直接改库（仅用于制造 P7/P8 才会产生的状态）"""
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "campus_market", "-e", statement],
        capture_output=True, text=True)
    if result.returncode != 0:
        print(f"[警告] SQL 执行失败（returncode={result.returncode}）：{(result.stderr or '').strip()}")
    return result.returncode == 0


def main():
    admin_password = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_password:
        print("错误：CAMPUS_ADMIN_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    username = "p4smoke" + stamp

    # ---------------- 准备：注册 + 登录 ----------------
    call("POST", "/auth/register",
         {"username": username, "password": "Test@123456", "nickname": "P4冒烟用户"}, expect_http=200)
    _, body, _, _ = call("POST", "/auth/login",
                         {"username": username, "password": "Test@123456"}, expect_http=200)
    token = (body or {}).get("data", {}).get("token")
    check(bool(token), "普通用户注册并登录")

    # 另一个用户，用于越权验证
    other = username + "b"
    call("POST", "/auth/register",
         {"username": other, "password": "Test@123456", "nickname": "P4冒烟用户B"}, expect_http=200)
    _, body, _, _ = call("POST", "/auth/login",
                         {"username": other, "password": "Test@123456"}, expect_http=200)
    other_token = (body or {}).get("data", {}).get("token")
    check(bool(other_token), "第二个用户注册并登录（越权测试用）")

    # ---------------- 取一个可用分类 ----------------
    _, body, _, _ = call("GET", "/categories/tree", expect_http=200)
    tree = (body or {}).get("data") or []
    category_id = None
    for node in tree:
        children = node.get("children") or []
        if children:
            category_id = children[0].get("id")
            break
    if category_id is None and tree:
        category_id = tree[0].get("id")
    check(category_id is not None, f"从公开分类树取到可用分类（id={category_id}）")

    # ============ ① 发布后状态为待审核，且不公开 ============
    payload = {"categoryId": category_id, "title": "P4冒烟商品" + stamp, "description": "冒烟描述",
               "price": 66.5, "originalPrice": 199, "conditionLevel": "LIKE_NEW",
               "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区图书馆"}
    _, body, _, _ = call("POST", "/products", payload, token=token, expect_http=200)
    data = (body or {}).get("data") or {}
    product_id = data.get("id")
    check(data.get("status") == "MANUAL_REVIEW" and data.get("statusLabel") == "人工复核中",
          f"发布商品成功且进入人工复核（id={product_id}；最小信息商品按规则引擎正确判人工复核）",
          detail=f"status={data.get('status')}")
    check("复核" in ((body or {}).get("message") or ""),
          "发布提示文案说明已提交人工复核", detail=(body or {}).get("message"))

    # 他人看不到（P5 公开列表实装前的等价证据）
    call("GET", f"/products/{product_id}", token=other_token, expect_http=403)
    print("       └─ 他人访问待审核商品详情被拒（403，未公开）")

    # ============ ② 参数校验：负价 / 必填 ============
    bad = dict(payload)
    bad["price"] = -1
    call("POST", "/products", bad, token=token, expect_http=400)
    print("       └─ 价格为负数被拒（400）")

    bad2 = dict(payload)
    bad2["title"] = ""
    call("POST", "/products", bad2, token=token, expect_http=400)
    print("       └─ 商品名称为空被拒（400）")

    # ============ ③ 图片上传与校验 ============
    call_multipart("/products/images", token, "readme.txt", "text/plain", "这不是图片".encode(),
                   expect_http=400)
    print("       └─ 上传 txt 被拒（400）")

    _, body, _, _ = call_multipart("/products/images", token, "fake.png", "image/png",
                                   "我其实不是 PNG".encode(), expect_http=400)
    check("有效的图片" in ((body or {}).get("message") or ""),
          "伪装成 png 的文本被魔术字节校验识破",
          detail=(body or {}).get("message"))

    _, body, _, _ = call_multipart("/products/images", None, "a.png", "image/png", PNG_1X1,
                                   expect_http=401)
    print("       └─ 未登录上传图片被拒（401）")

    _, body, _, _ = call_multipart("/products/images", token, "ok.png", "image/png", PNG_1X1,
                                   expect_http=200)
    url1 = ((body or {}).get("data") or {}).get("url")
    check(bool(url1) and url1.startswith("/api/uploads/products/"),
          f"上传真实 PNG 成功并返回 URL（{url1}）")
    uploaded_urls.append(url1)

    # 静态资源可匿名访问（P5 公开市场里图片要能被游客加载）
    req = urllib.request.Request(BASE.replace("/api", "") + url1, method="GET")
    status, _, ctype, raw = _send(req, "GET", url1, expect_http=200)
    check(len(raw) == len(PNG_1X1), f"上传的图片可匿名访问且内容一致（{len(raw)} 字节）")

    # 外链图片地址被拒
    bad3 = dict(payload)
    bad3["images"] = ["https://evil.example.com/a.png"]
    call("POST", "/products", bad3, token=token, expect_http=400)
    print("       └─ 非本系统上传的图片地址被拒（400）")

    # ============ ④ 编辑：仅本人 + 重新进入待审核 ============
    _, body, _, _ = call("PUT", f"/products/{product_id}",
                         {**payload, "images": [url1]}, token=other_token, expect_http=403)
    print("       └─ 他人编辑商品被拒（403）")
    call("DELETE", f"/products/{product_id}", token=other_token, expect_http=403)
    print("       └─ 他人删除商品被拒（403）")
    call("PUT", f"/products/{product_id}/status", {"status": "OFF_SHELF"},
         token=other_token, expect_http=403)
    print("       └─ 他人变更商品状态被拒（403）")

    # 造一个"在售"状态（审核链路 P7 才有，这里直接改库），验证编辑后重审
    sql(f"UPDATE product SET status='ON_SALE', reject_reason='历史拒绝原因' WHERE id={product_id};")
    _, body, _, _ = call("PUT", f"/products/{product_id}",
                         {**payload, "title": "P4冒烟商品改" + stamp, "images": [url1]},
                         token=token, expect_http=200)
    data = (body or {}).get("data") or {}
    check(data.get("status") == "MANUAL_REVIEW" and data.get("statusLabel") == "人工复核中",
          "在售商品被编辑后重新进入人工复核（最小信息商品，规则引擎再次判人工复核）")
    check(data.get("rejectReason") is None, "重新提交后历史拒绝原因被清空（null）",
          detail=f"rejectReason={data.get('rejectReason')}")
    check(data.get("coverImage") == url1, "相册第一张自动成为主图")
    check(len(data.get("images") or []) == 1, "详情返回相册图片")

    # 追加图片接口
    _, body, _, _ = call_multipart(f"/products/{product_id}/images", token, "second.png",
                                   "image/png", PNG_1X1, expect_http=200)
    images = ((body or {}).get("data") or {}).get("images") or []
    check(len(images) == 2, f"POST /products/{{id}}/images 追加图片成功（当前 {len(images)} 张）")
    for item in images:
        if item.get("url") not in uploaded_urls:
            uploaded_urls.append(item["url"])

    # ============ ⑤ 状态流转：下架 / 重新申请 ============
    call("PUT", f"/products/{product_id}/status", {"status": "OFF_SHELF"}, token=token,
         expect_http=400)
    print("       └─ 审核中（含人工复核）商品不允许直接下架（400）")

    sql(f"UPDATE product SET status='ON_SALE' WHERE id={product_id};")
    _, body, _, _ = call("PUT", f"/products/{product_id}/status", {"status": "OFF_SHELF"},
                         token=token, expect_http=200)
    check(((body or {}).get("data") or {}).get("status") == "OFF_SHELF", "在售商品下架成功")

    _, body, _, _ = call("PUT", f"/products/{product_id}/status", {"status": "PENDING_REVIEW"},
                         token=token, expect_http=200)
    check(((body or {}).get("data") or {}).get("status") == "MANUAL_REVIEW",
          "已下架商品重新申请上架 → 进入人工复核（最小信息商品，重新触发审核）")

    call("PUT", f"/products/{product_id}/status", {"status": "ON_SALE"}, token=token, expect_http=400)
    print("       └─ 禁止把审核中的商品直接置为在售（400，防绕过审核）")

    # ============ ⑥ 删除规则 ============
    sql(f"UPDATE product SET status='ON_SALE' WHERE id={product_id};")
    _, body, _, _ = call("DELETE", f"/products/{product_id}", token=token, expect_http=409)
    check("下架" in ((body or {}).get("message") or ""), "在售商品不允许直接删除，提示先下架",
          detail=(body or {}).get("message"))

    sql(f"UPDATE product SET status='TRADING' WHERE id={product_id};")
    call("DELETE", f"/products/{product_id}", token=token, expect_http=409)
    print("       └─ 交易中商品不允许删除（409）")

    sql(f"UPDATE product SET status='SOLD' WHERE id={product_id};")
    call("PUT", f"/products/{product_id}", payload, token=token, expect_http=409)
    print("       └─ 已售出商品不允许编辑（409）")

    sql(f"UPDATE product SET status='OFF_SHELF' WHERE id={product_id};")
    call("DELETE", f"/products/{product_id}", token=token, expect_http=200)
    check(True, "已下架商品删除成功")
    call("GET", f"/products/{product_id}", token=token, expect_http=410)
    print("       └─ 已删除商品详情返回 410")

    # ============ ⑦ 我的商品分组统计 ============
    _, body, _, _ = call("GET", "/products/my/stats", token=token, expect_http=200)
    stats = (body or {}).get("data") or {}
    check("PENDING_REVIEW" in stats and "DRAFT" in stats,
          f"我的商品分组统计返回全量状态键（{len(stats)} 个）")

    _, body, _, _ = call("GET", "/products/my?pageNum=1&pageSize=5", token=token, expect_http=200)
    page = (body or {}).get("data") or {}
    check(page.get("total") == 0, "删除后我的商品列表已无记录", detail=f"total={page.get('total')}")

    # ---------------- 清理 ----------------
    sql("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p4smoke%');"
        "DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p4smoke%');"
        "DELETE FROM user WHERE username LIKE 'p4smoke%';")

    removed = 0
    for url in uploaded_urls:
        if not url or not url.startswith("/api/uploads/"):
            continue
        rel = url[len("/api/uploads/"):]
        path = os.path.join(UPLOAD_ROOT, *rel.split("/"))
        if os.path.isfile(path):
            os.remove(path)
            removed += 1
    print(f"\n清理完成：冒烟用户与商品已删除，上传图片文件清理 {removed} 个")

    print(f"\n===== 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
