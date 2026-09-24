#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P15 管理员数据统计 —— HTTP 冒烟（scripts/p15_smoke.py）。

前置：后端已在 8081 运行（cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run）
     且已 source scripts/dev-env.sh（脚本要读 CAMPUS_ADMIN_PASSWORD / DB_PASSWORD）。

**指纹自检**（防止 8081 上跑的是旧代码）：管理员访问 GET /admin/stats/overview，
旧代码没有这个处理器 → 404，直接退出。

覆盖：
  1. 指纹自检（管理员可查总览）
  2. 鉴权：普通用户 403 / 未登录 401
  3. 无任何写入入口：POST / PUT 统计接口均不可用
  4. 字段完备：20 个统计字段齐全，计数非负
  5. 数字与库实况一致（第一验收标准）：接口值 == docker exec information_schema 实测值
  6. 数字会随业务变化：注册新用户 → userTotal +1（禁止静态数字的直接证据）
  7. 清理：p15smoke* 前缀数据归零（判脏用前缀，不数全表）

用法（项目根目录）：
    source scripts/dev-env.sh && python scripts/p15_smoke.py
"""
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.request

BASE = "http://localhost:8081/api"
opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
PWD = "Test@123456"

PASS = 0
FAIL = 0


def ok(cond, label, actual=""):
    global PASS, FAIL
    if cond:
        PASS += 1
        print(f"  [PASS] {label}")
    else:
        FAIL += 1
        print(f"  [FAIL] {label} —— 实际 {actual}")


def eq(actual, expected, label):
    ok(actual == expected, f"{label} = {expected}", f"实际 {actual}")


def call(method, path, body=None, token=None):
    url = BASE + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = urllib.request.Request(url, data=data, method=method)
    if data is not None:
        req.add_header("Content-Type", "application/json")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    try:
        with opener.open(req, timeout=20) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw)
        except json.JSONDecodeError:
            return e.code, {"raw": raw}


def d(body):
    return (body or {}).get("data") or {}


def mysql(statement):
    r = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}",
         "--default-character-set=utf8mb4", "campus_market", "-N", "-e", statement],
        capture_output=True)
    return (r.stdout or b"").decode("utf-8", errors="replace").strip()


def login(username, password):
    st, body = call("POST", "/auth/login", {"username": username, "password": password})
    if st != 200:
        print(f"[致命] 登录失败 {username}：HTTP {st} {body}")
        sys.exit(3)
    return d(body).get("token")


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：请先 source scripts/dev-env.sh")
        sys.exit(2)
    admin_user = os.environ.get("CAMPUS_ADMIN_USERNAME", "admin")
    admin_pwd = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_pwd:
        print("错误：缺少 CAMPUS_ADMIN_PASSWORD（应在 docker/.env 中）")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    probe_user = "p15smokeu" + stamp

    print(f"== P15 统计冒烟（管理员 {admin_user} / 探针用户 {probe_user}）==")
    token_admin = login(admin_user, admin_pwd)
    # 造数前基线：用户总数（注册探针用户之前拍，供第 7 步闭环校验）
    user_base = int(mysql("SELECT COUNT(*) FROM user;"))

    # ---------- 1) 指纹自检 ----------
    print("== 1) 指纹自检：/admin/stats/overview 是否存在 ==")
    st, body = call("GET", "/admin/stats/overview", token=token_admin)
    if st == 404:
        print("[致命] 8081 上运行的是 P15 之前的旧代码（无统计接口）—— 请重启后端后重试")
        sys.exit(4)
    eq(st, 200, "指纹自检 GET /admin/stats/overview")
    stats = d(body)

    # ---------- 2) 鉴权 ----------
    print("== 2) 鉴权：普通用户 403 / 未登录 401 ==")
    call("POST", "/auth/register", {"username": probe_user, "password": PWD, "nickname": "冒烟探针"})
    token_user = login(probe_user, PWD)
    st, _ = call("GET", "/admin/stats/overview", token=token_user)
    eq(st, 403, "普通用户访问统计接口")
    st, _ = call("GET", "/admin/stats/overview", token=None)
    eq(st, 401, "未登录访问统计接口")

    # ---------- 3) 无写入入口 ----------
    print("== 3) 统计接口没有写入入口 ==")
    st, _ = call("POST", "/admin/stats/overview", {"userTotal": 0}, token=token_admin)
    ok(st != 200, f"POST 统计接口不可用（实际 {st}）", f"HTTP {st}")
    st, _ = call("PUT", "/admin/stats/overview", {"userTotal": 0}, token=token_admin)
    ok(st != 200, f"PUT 统计接口不可用（实际 {st}）", f"HTTP {st}")

    # ---------- 4) 字段完备 ----------
    print("== 4) 20 个统计字段齐全、计数非负 ==")
    counters = ["userTotal", "productTotal", "productOnSale", "productPendingReview",
                "productManualReview", "tradeTotal", "tradeCompleted", "auditPassed",
                "auditRejected", "aiAuditTotal", "aiAutoPass", "aiAutoReject",
                "aiToManual", "manualReviewCount", "reviewTotal",
                "creditExcellent", "creditGood", "creditMedium", "creditLow"]
    ok(all(stats.get(f) is not None for f in counters), "全部计数字段非 null",
       str([f for f in counters if stats.get(f) is None]))
    ok(all(isinstance(stats.get(f), (int, float)) and stats.get(f) >= 0 for f in counters),
       "全部计数字段为非负数字", "存在负值或非数字")
    ok("reviewAvgRating" in stats and "creditAvgScore" in stats, "两个平均值字段存在")
    ok(all(k not in stats for k in ("phone", "email", "studentNo", "password")),
       "不含隐私字段")

    # ---------- 5) 数字与库实况一致 ----------
    print("== 5) 接口值 == information_schema 实测值（第一验收标准）==")
    # 必须重新拉取：探针用户在第 2 步注册，第 1 步的旧响应不含它
    st5, body = call("GET", "/admin/stats/overview", token=token_admin)
    eq(st5, 200, "重新拉取统计总览")
    stats = d(body)
    eq(stats.get("userTotal"), int(mysql("SELECT COUNT(*) FROM user;")), "userTotal 与库一致")
    eq(stats.get("productTotal"), int(mysql("SELECT COUNT(*) FROM product WHERE deleted=0;")),
       "productTotal 与库一致")
    eq(stats.get("productOnSale"),
       int(mysql("SELECT COUNT(*) FROM product WHERE deleted=0 AND status='ON_SALE';")),
       "productOnSale 与库一致")
    eq(stats.get("productManualReview"),
       int(mysql("SELECT COUNT(*) FROM product WHERE deleted=0 AND status='MANUAL_REVIEW';")),
       "productManualReview 与库一致（按商品状态口径）")
    eq(stats.get("tradeTotal"), int(mysql("SELECT COUNT(*) FROM trade;")), "tradeTotal 与库一致")
    eq(stats.get("tradeCompleted"),
       int(mysql("SELECT COUNT(*) FROM trade WHERE status='COMPLETED';")), "tradeCompleted 与库一致")
    eq(stats.get("aiAuditTotal"),
       int(mysql("SELECT COUNT(*) FROM product_audit WHERE audit_source='AI';")), "aiAuditTotal 与库一致")
    eq(stats.get("manualReviewCount"),
       int(mysql("SELECT COUNT(*) FROM product_audit WHERE audit_source='MANUAL';")),
       "manualReviewCount 与库一致")
    eq(stats.get("reviewTotal"), int(mysql("SELECT COUNT(*) FROM review WHERE deleted=0;")),
       "reviewTotal 与库一致")

    # ---------- 6) 数字会随业务变化（证明不是静态数字） ----------
    print("== 6) 动态一致性：再注册一个探针用户 → userTotal +1 ==")
    probe2 = "p15smoked" + stamp
    call("POST", "/auth/register", {"username": probe2, "password": PWD, "nickname": "冒烟探针2"})
    _, body = call("GET", "/admin/stats/overview", token=token_admin)
    eq(d(body).get("userTotal"), user_base + 2, "注册探针后 userTotal = 基线+2（数字随业务变化）")

    # ---------- 7) 清理 ----------
    print("== 7) 清理 p15smoke* 数据 ==")
    cond = "username LIKE 'p15smoke%'"
    ids = f"(SELECT id FROM user WHERE {cond})"
    mysql(f"DELETE FROM review WHERE reviewer_id IN {ids} OR reviewee_id IN {ids};")
    mysql(f"DELETE FROM trade WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM message WHERE conversation_id IN "
          f"(SELECT id FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids});")
    mysql(f"DELETE FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM product WHERE user_id IN {ids};")
    mysql(f"DELETE FROM product_audit WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user_credit WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user WHERE {cond};")
    left = mysql(f"SELECT COUNT(*) FROM user WHERE {cond};")
    eq(left, "0", "清理后 p15smoke* 用户数")
    after = int(mysql("SELECT COUNT(*) FROM user;"))
    eq(after, user_base, "清理后用户总数回到造数前基线（动态一致性闭环）")

    print(f"===== P15 冒烟最终：{PASS} 通过 / {FAIL} 失败 =====")
    sys.exit(0 if FAIL == 0 else 1)


if __name__ == "__main__":
    main()
