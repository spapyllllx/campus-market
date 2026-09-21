#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P3 分类与商品基础联调冒烟脚本（scripts/p3_smoke.py）。

用途：真实启动后端（8081）后运行，走 HTTP 验证 P3 全链路，
覆盖任务书三条硬性要求 + 商品草稿 CRUD。跑完自动清理测试数据。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    python scripts/p3_smoke.py

说明：
- 使用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p3smoke 前缀；分类 smoke 创建后经 API 删除，
  用户与其 user_credit 由本脚本直接 SQL 清理（等价于 P2 冒烟的清理方式）。
"""
import json
import os
import sys
import time
import urllib.request
import urllib.error

BASE = "http://localhost:8081/api"

# 禁用一切代理（否则本机 http_proxy 环境变量会把 localhost 请求送进代理）
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))

passed = 0
failed = 0


def call(method, path, body=None, token=None, expect_http=None):
    """发请求并返回 (http_status, parsed_json_body_or_None)"""
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=15) as resp:
            status = resp.status
            raw = resp.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        status = e.code
        raw = e.read().decode("utf-8")
    try:
        parsed = json.loads(raw)
    except json.JSONDecodeError:
        parsed = None
    if expect_http is not None:
        check(status == expect_http,
              f"{method} {path} HTTP={status}（预期 {expect_http}）",
              detail=None if parsed is None else parsed.get("message"))
    return status, parsed


def check(cond, label, detail=None):
    global passed, failed
    mark = "PASS" if cond else "FAIL"
    if cond:
        passed += 1
    else:
        failed += 1
    print(f"[{mark}] {label}" + (f"  —— {detail}" if detail and not cond else ""))


def main():
    # 准备：管理员口令来自环境（scripts/dev-env.sh 已从 docker/.env 加载）
    admin_password = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_password:
        print("错误：CAMPUS_ADMIN_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    username = "p3smoke" + stamp
    suffix = "p3smoke" + stamp

    # ① 公开分类树（游客可访问）
    status, body = call("GET", "/categories/tree", expect_http=200)
    tree = body.get("data") or []
    check(body.get("code") == 200 and len(tree) >= 10,
          f"公开分类树无需登录可访问（一级分类 {len(tree)} 个）")

    # ② 管理员登录
    status, body = call("POST", "/auth/login",
                        {"username": "admin", "password": admin_password}, expect_http=200)
    admin_token = (body.get("data") or {}).get("token")
    check(bool(admin_token), "管理员登录获取令牌")

    # ③ 管理员全量树（含停用）
    status, body = call("GET", "/admin/categories/tree", token=admin_token, expect_http=200)
    check(body.get("code") == 200, "管理员全量分类树可访问")

    # ④ 注册 + 登录普通用户
    call("POST", "/auth/register",
         {"username": username, "password": "Test@123456", "nickname": "冒烟用户"}, expect_http=200)
    status, body = call("POST", "/auth/login",
                        {"username": username, "password": "Test@123456"}, expect_http=200)
    user_token = (body.get("data") or {}).get("token")
    check(bool(user_token), "普通用户注册并登录")

    # ⑤ 非管理员不能建分类
    call("POST", "/admin/categories",
         {"name": "越权分类", "code": suffix + "hack", "parentId": 0},
         token=user_token, expect_http=403)
    print("       └─ 普通用户建分类被拒（403）")

    # ⑥ 管理员创建分类（名称带时间戳：即使清理失败也不会与下一轮撞名）
    status, body = call("POST", "/admin/categories",
                        {"name": "冒烟分类" + stamp, "code": suffix + "cat", "parentId": 0, "sortOrder": 999},
                        token=admin_token, expect_http=200)
    cat_id = (body.get("data") or {}).get("id")
    check(bool(cat_id), f"管理员创建分类成功（id={cat_id}）")

    # ⑦ 同级同名被拒（分类名唯一）
    status, body = call("POST", "/admin/categories",
                        {"name": "冒烟分类", "code": suffix + "other", "parentId": 0},
                        token=admin_token, expect_http=409)
    print("       └─ 同级同名分类被拒（409 CONFLICT）")

    # ⑧ 用户发布商品挂该分类 → DRAFT
    status, body = call("POST", "/products",
                        {"categoryId": cat_id, "title": "冒烟测试商品", "price": 66.5,
                         "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                         "tradeLocation": "东区图书馆"},
                        token=user_token, expect_http=200)
    data = body.get("data") or {}
    product_id = data.get("id")
    check(data.get("status") == "DRAFT" and data.get("statusLabel") == "草稿"
          and data.get("categoryName") == "冒烟分类" + stamp,
          "发布商品成功且为草稿态（带分类名与中文状态）")

    # ⑨ 删除被商品引用的分类 → 409（保护策略）
    status, body = call("DELETE", f"/admin/categories/{cat_id}",
                        token=admin_token, expect_http=409)
    print(f"       └─ 拒绝原因：{body.get('message')}")

    # ⑩ 我的商品列表
    status, body = call("GET", "/products/my?pageNum=1&pageSize=5",
                        token=user_token, expect_http=200)
    page = body.get("data") or {}
    check(page.get("total", 0) >= 1, "我的商品列表可查询（分页结构正常）")

    # ⑪ 停用是被引用分类的正确下线路径（保护语义：含历史商品的引用不随商品删除解除）
    status, body = call("PUT", f"/admin/categories/{cat_id}",
                        {"name": "冒烟分类" + stamp, "code": suffix + "cat", "parentId": 0,
                         "sortOrder": 999, "status": "DISABLED"},
                        token=admin_token, expect_http=200)
    check(body.get("code") == 200 and (body.get("data") or {}).get("status") == "DISABLED",
          "被引用分类的正确下线方式是「停用」（停用成功）")

    # 停用后公开树立即消失，管理员树仍可见
    status, body = call("GET", "/categories/tree", expect_http=200)
    public_ids = [n.get("id") for n in (body.get("data") or [])]
    status, body = call("GET", "/admin/categories/tree", token=admin_token, expect_http=200)
    admin_ids = [n.get("id") for n in (body.get("data") or [])]
    check(cat_id not in public_ids and cat_id in admin_ids,
          "停用分类从公开树消失，管理员树仍可见")

    # ⑫ 清理：删商品 → 删用户（分类为保护策略保留，直接 SQL 清理冒烟数据）
    call("DELETE", f"/products/{product_id}", token=user_token, expect_http=200)

    import subprocess
    # 顺序重要：product.user_id 有外键 fk_product_user 引用 user，
    # 逻辑删除的商品行物理仍在 —— 必须先删 product 再删 user，否则 ERROR 1451。
    # 条件一律用 ASCII 锚点（username 前缀）：中文 LIKE 条件经 Windows subprocess
    # 编码转换后匹配不到行（实测踩坑），且后续 DELETE 被外键拦下极难排查。
    sql = ("DELETE FROM product WHERE user_id IN "
           "(SELECT id FROM user WHERE username LIKE 'p3smoke%');"
           "DELETE FROM user_credit WHERE user_id IN "
           "(SELECT id FROM user WHERE username LIKE 'p3smoke%');"
           "DELETE FROM user WHERE username LIKE 'p3smoke%';"
           "DELETE FROM category WHERE code LIKE 'p3smoke%';")
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "campus_market", "-e", sql],
        capture_output=True, text=True)
    if result.returncode != 0:
        # 静默的清理失败会让下一轮调试者困惑很久 —— 必须把原因打出来
        print(f"\n[警告] SQL 清理失败（returncode={result.returncode}）：")
        print((result.stderr or "").strip() or "(无 stderr，可能是 docker 不在 Python 可见的 PATH 中)")
        print("请手工执行：source scripts/dev-env.sh 后重跑本脚本，或手工清理 p3smoke% 数据")
    else:
        print(f"\n清理完成（用户 {username}、冒烟商品与冒烟分类均已删除）")

    print(f"\n===== 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
