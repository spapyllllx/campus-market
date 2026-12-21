#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P14 用户信誉分 —— HTTP 冒烟（scripts/p14_smoke.py）。

前置：后端已在 8081 运行（cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run）

**指纹自检**（防止 8081 上跑的是旧代码）：带令牌访问 GET /users/{id}/credit，
旧代码没有这个处理器 → 404，直接退出。

覆盖：
  1. 指纹自检
  2. 交易终态驱动统计：complete → completed/total 计数；cancel → cancelled 计数、total 不含取消
  3. 评分 → 分数：1★ -2、5★ +2（含 clamp 上限 100）
  4. 好评修复扣分：扣分后再得 5★ 把分修回来
  5. 评价别人不影响自己的分数（只有被评价人变）
  6. 未登录 401 / 用户不存在 410
  7. 无任何写入入口：POST / PUT 信誉接口均不可用
  8. 幂等：重复查分一致，且 DB 值与接口值一致（接口不是缓存/假数据）
  9. 清理：p14smoke* 前缀数据归零（判脏用前缀，不数全表）

用法（项目根目录）：
    source scripts/dev-env.sh && python scripts/p14_smoke.py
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


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    buyer = "p14smokeb" + stamp
    seller = "p14smokes" + stamp
    tag = "P14S" + stamp

    print(f"== P14 信誉分冒烟（买家 {buyer} / 卖家 {seller}）==")

    def reg_login(username, nickname):
        call("POST", "/auth/register", {"username": username, "password": PWD, "nickname": nickname})
        st, body = call("POST", "/auth/login", {"username": username, "password": PWD})
        if st != 200:
            print(f"[致命] 登录失败 {username}：HTTP {st} {body}")
            sys.exit(3)
        return d(body).get("token"), (d(body).get("user") or {}).get("id")

    st, tree = call("GET", "/categories/tree")
    if st != 200:
        print(f"[致命] 后端不通（HTTP {st}）—— 请先启动后端"); sys.exit(3)
    child = None
    for node in d(tree):
        for c in node.get("children") or []:
            child = c.get("id"); break
        if child:
            break

    b_tok, b_id = reg_login(buyer, "冒烟买家")
    s_tok, s_id = reg_login(seller, "冒烟卖家")

    # ---------- 1) 指纹自检 ----------
    print("== 1) 指纹自检：/users/{id}/credit 是否存在 ==")
    st, body = call("GET", f"/users/{s_id}/credit", token=b_tok)
    if st == 404:
        print("[致命] 8081 上运行的是 P14 之前的旧代码（无信誉接口）—— 请重启后端后重试")
        sys.exit(4)
    eq(st, 200, "指纹自检 GET /users/{id}/credit")
    eq(d(body).get("creditScore"), 100, "新用户初始信誉分")

    # ---------- 2) 交易终态驱动统计 ----------
    print("== 2) 交易终态 → 信誉统计 ==")

    def publish(title):
        _, body = call("POST", "/products", {
            "categoryId": child, "title": title, "description": "P14 冒烟用商品",
            "price": 100, "originalPrice": 299, "conditionLevel": "LIKE_NEW",
            "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}, token=s_tok)
        return d(body).get("id")

    def new_trade(pid):
        _, c = call("POST", "/conversations", {"productId": pid}, token=b_tok)
        cid = d(c).get("id")
        _, t = call("POST", "/trades", {"conversationId": cid, "productId": pid}, token=b_tok)
        return d(t).get("id")

    def act(tid, action, token):
        st, _ = call("POST", f"/trades/{tid}/{action}", None, token=token)
        return st

    def pay(tid, token):
        # 2026-11-18 迭代十：完成前置 = 买家模拟支付
        st, _ = call("POST", f"/trades/{tid}/pay", {"payMethod": "WECHAT"}, token=token)
        return st

    p1 = publish(f"{tag} 完成用")
    p2 = publish(f"{tag} 取消用")
    mysql(f"UPDATE product SET status='ON_SALE' WHERE id IN ({p1},{p2});")

    t1 = new_trade(p1)
    act(t1, "accept", s_tok); pay(t1, b_tok); eq(act(t1, "complete", b_tok), 200, "交易①完成")

    _, c1 = call("GET", f"/users/{s_id}/credit", token=b_tok)
    eq(d(c1).get("completedTrades"), 1, "完成后 completedTrades")
    eq(d(c1).get("totalTrades"), 1, "完成后 totalTrades")
    eq(d(c1).get("cancelledTrades"), 0, "完成后 cancelledTrades")

    t2 = new_trade(p2)
    act(t2, "accept", s_tok)
    eq(act(t2, "cancel", s_tok), 200, "交易②取消")
    _, c2 = call("GET", f"/users/{s_id}/credit", token=b_tok)
    eq(d(c2).get("cancelledTrades"), 1, "取消后 cancelledTrades")
    eq(d(c2).get("totalTrades"), 1, "取消不计入 totalTrades（不含已取消）")

    # ---------- 3) 评分 → 分数 ----------
    print("== 3) 评分 → 信誉分（1★ -2 / 5★ +2，上限 100）==")
    eq(call("POST", "/reviews", {"tradeId": t1, "rating": 1, "content": tag + " 差评"}, token=b_tok)[0],
       200, "买家对卖家 1★")
    _, c3 = call("GET", f"/users/{s_id}/credit", token=b_tok)
    eq(d(c3).get("creditScore"), 98, "1★ 后卖家分数 100-2")
    eq(d(c3).get("receivedReviews"), 1, "收到评价数")
    eq(d(c3).get("badReviews"), 1, "差评数")
    eq(round(float(d(c3).get("averageRating")), 2), 1.0, "平均分")

    eq(call("POST", "/reviews", {"tradeId": t1, "rating": 5, "content": tag + " 好评"}, token=s_tok)[0],
       200, "卖家对买家 5★")
    _, c4 = call("GET", f"/users/{b_id}/credit", token=s_tok)
    eq(d(c4).get("creditScore"), 100, "5★ 后买家分数 clamp 到 100（不会 102）")
    eq(d(c4).get("goodReviews"), 1, "好评数")

    # 评价别人不影响自己：买家发出 1★ 后自己的分仍是 100
    _, c5 = call("GET", f"/users/{b_id}/credit", token=b_tok)
    eq(d(c5).get("creditScore"), 100, "评价人不因自己发出的评价而改变分数")

    # ---------- 4) 好评修复扣分 ----------
    print("== 4) 好评修复此前的扣分（98 → 100）==")
    p3 = publish(f"{tag} 修复用")
    mysql(f"UPDATE product SET status='ON_SALE' WHERE id={p3};")
    t3 = new_trade(p3)
    act(t3, "accept", s_tok); pay(t3, b_tok); act(t3, "complete", b_tok)
    eq(call("POST", "/reviews", {"tradeId": t3, "rating": 5, "content": tag + " 这次好评"}, token=b_tok)[0],
       200, "买家再给卖家 5★")
    _, c6 = call("GET", f"/users/{s_id}/credit", token=b_tok)
    eq(d(c6).get("creditScore"), 100, "98 + 2 = 100（好评修复扣分）")
    eq(d(c6).get("receivedReviews"), 2, "共收到 2 条评价")
    eq(d(c6).get("goodReviews"), 1, "好评 1 条")
    eq(d(c6).get("badReviews"), 1, "差评 1 条")

    # ---------- 5) 鉴权与错误码 ----------
    print("== 5) 鉴权与错误码 ==")
    st, _ = call("GET", f"/users/{s_id}/credit", token=None)
    eq(st, 401, "未登录查信誉明细")
    _, body = call("GET", "/users/99999999/credit", token=b_tok)
    eq((body or {}).get("code"), 410, "用户不存在业务码")

    # ---------- 6) 无写入入口 ----------
    print("== 6) 信誉分没有任何写入入口 ==")
    st, _ = call("POST", f"/users/{s_id}/credit", {"creditScore": 0}, token=b_tok)
    ok(st != 200, f"POST 信誉接口不可用（实际 {st}）", f"HTTP {st}")
    st, _ = call("PUT", f"/users/{s_id}/credit", {"creditScore": 0}, token=b_tok)
    ok(st != 200, f"PUT 信誉接口不可用（实际 {st}）", f"HTTP {st}")

    # ---------- 7) 接口值与 DB 一致（不是缓存/假数据） ----------
    print("== 7) 接口值 = DB 值（全量重算已落库）==")
    _, c7 = call("GET", f"/users/{s_id}/credit", token=b_tok)
    db_score = mysql(f"SELECT credit_score FROM user_credit WHERE user_id={s_id};")
    eq(db_score, str(d(c7).get("creditScore")), "DB credit_score 与接口一致")
    db_reviews = mysql(f"SELECT received_reviews FROM user_credit WHERE user_id={s_id};")
    eq(db_reviews, str(d(c7).get("receivedReviews")), "DB received_reviews 与接口一致")
    # 重复查询一致（幂等）
    _, c8 = call("GET", f"/users/{s_id}/credit", token=b_tok)
    eq(d(c8).get("creditScore"), d(c7).get("creditScore"), "重复查询结果一致（幂等）")

    # ---------- 8) 清理 ----------
    print("== 8) 清理 p14smoke* 数据 ==")
    cond = "username LIKE 'p14smoke%'"
    ids = f"(SELECT id FROM user WHERE {cond})"
    mysql(f"DELETE FROM review WHERE reviewer_id IN {ids} OR reviewee_id IN {ids};")
    mysql(f"DELETE FROM trade WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM message WHERE conversation_id IN "
          f"(SELECT id FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids});")
    mysql(f"DELETE FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM product WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user_credit WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user WHERE {cond};")
    left = mysql(f"SELECT COUNT(*) FROM user WHERE {cond};")
    eq(left, "0", "清理后 p14smoke* 用户数")

    print(f"===== P14 冒烟结果：{PASS} 通过 / {FAIL} 失败 =====")
    sys.exit(0 if FAIL == 0 else 1)


if __name__ == "__main__":
    main()
