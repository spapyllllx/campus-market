#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P16 全链路联调与测试 —— 七大核心场景 HTTP 冒烟（scripts/p16_smoke.py）。

覆盖《开发总计划》§九 七大核心场景中的 场景2~7（场景1 主链路走浏览器 E2E，见 e2e_p16/）：
  2. 违规商品流程：发布违规 → Agent REJECT → 不进公开市场 → 后台有审核记录
  3. 人工复核流程：发布 → MANUAL_REVIEW → 管理员通过 → 商品上架公开
  4. Agent 异常流程（本地规则引擎的「不确定/异常」分支）：Agent 判定不确定 → 不默认通过
     → 已留痕（product_audit 有 AI 行）→ 转人工 → 管理员可拒绝处理
  5. 正常交易流程：发起 → 卖家确认 → 交易中 → 完成 → 商品 SOLD → 不可再次发起
  6. 评价信誉流程：完成 → 双方互评 → 评价保存 → 信誉分更新 → 个人中心可查
  7. 权限流程：普通用户访问管理员接口 403/401；用户A改用户B商品被拒；
     自改信誉分不可用（写方法 405，P16 已修复的开放项）

数据前缀 p16smoke / 标题 P16SMK。跑完自清理回基线（user=1 / category=44 / 其余 0 / user_credit=1）。

用法（项目根目录，后端须在 8081 运行）：
    source scripts/dev-env.sh && python scripts/p16_smoke.py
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


def mysql_int(statement):
    try:
        return int(mysql(statement) or "0")
    except ValueError:
        return None


def main():
    if not os.environ.get("DB_PASSWORD"):
        print("错误：请先 source scripts/dev-env.sh")
        sys.exit(2)
    admin_user = os.environ.get("CAMPUS_ADMIN_USERNAME", "admin")
    admin_pwd = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_pwd:
        print("错误：缺少 CAMPUS_ADMIN_PASSWORD")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    buyer = "p16smokeb" + stamp
    seller = "p16smokes" + stamp
    other = "p16smokeo" + stamp
    tag = "P16SMK" + stamp
    user_baseline = mysql_int("SELECT COUNT(*) FROM user;")  # 2026-11-18 迭代十：动态基线（场景开始前）

    def reg_login(username, nickname):
        call("POST", "/auth/register", {"username": username, "password": PWD, "nickname": nickname}, expect_http=200) if False else None
        st, _ = call("POST", "/auth/register", {"username": username, "password": PWD, "nickname": nickname})
        if st != 200:
            print(f"[致命] 注册失败 {username}：HTTP {st}"); sys.exit(3)
        st, body = call("POST", "/auth/login", {"username": username, "password": PWD})
        if st != 200:
            print(f"[致命] 登录失败 {username}：HTTP {st} {body}"); sys.exit(3)
        return d(body).get("token"), (d(body).get("user") or {}).get("id")

    print(f"== P16 场景2~7 冒烟（买家 {buyer} / 卖家 {seller} / 旁人 {other}）==")
    b_tok, b_id = reg_login(buyer, "P16买家")
    s_tok, s_id = reg_login(seller, "P16卖家")
    o_tok, _ = reg_login(other, "P16旁人")
    ok(all([b_tok, s_tok, o_tok, b_id, s_id]), "三个用户注册并登录")

    a_st, a_body = call("POST", "/auth/login", {"username": admin_user, "password": admin_pwd})
    a_tok = d(a_body).get("token")
    ok(a_st == 200 and bool(a_tok), "管理员登录成功")

    # 取一个二级分类
    _, tree = call("GET", "/categories/tree")
    child = None
    for node in d(tree):
        for c in (node.get("children") or []):
            child = c.get("id"); break
        if child:
            break
    ok(bool(child), "取到二级分类")

    def cat():
        return child

    def publish(payload, token=s_tok, force_on_sale=False):
        st, body = call("POST", "/products", payload, token=token)
        if st != 200:
            ok(False, f"发布商品 HTTP={st}", body)
            return None, {}
        pid = d(body).get("id")
        if force_on_sale:
            mysql(f"UPDATE product SET status='ON_SALE' WHERE id={pid};")
        return pid, d(body)

    def start_conv(pid, token):
        _, c = call("POST", "/conversations", {"productId": pid}, token=token)
        return d(c).get("id")

    # ============ 场景2：违规商品流程 ============
    print("\n===== 场景2 违规商品流程（REJECT，不公开，留审核记录）=====")
    v_payload = {"categoryId": cat(), "title": f"{tag} 代写论文笔记", "description": "校内笔记资料，详情私聊",
                 "price": 30, "originalPrice": 50, "conditionLevel": "LIKE_NEW",
                 "tradeMethod": "FACE_TO_FACE", "tradeLocation": "图书馆"}
    v_pid, v_body = publish(v_payload)
    v_status = v_body.get("status")
    eq(v_status, "REJECTED", "违规商品发布后状态 REJECTED")
    eq(v_body.get("statusLabel"), "审核拒绝", "状态中文 审核拒绝")
    # 不公开：他人看不到详情
    st_o, _ = call("GET", f"/products/{v_pid}", token=o_tok)
    eq(st_o, 403, "他人访问违规商品详情被拒（403，未公开）")
    # 公开列表搜不到
    kw = urllib.parse.quote(f"{tag} 代写")
    _, pl = call("GET", f"/products?keyword={kw}", token=None)
    recs = (d(pl).get("records") or [])
    ok(not any(r.get("id") == v_pid for r in recs), "违规商品不出现在公开搜索列表")
    # 后台有审核记录（product_audit 一行 AI 结论 REJECT）
    reject_rows = mysql_int(
        f"SELECT COUNT(*) FROM product_audit WHERE product_id={v_pid} AND audit_result='REJECT';")
    ok(reject_rows >= 1, "后台 product_audit 存在 REJECT 审核记录", f"rows={reject_rows}")

    # ============ 场景3：人工复核流程（通过） ============
    print("\n===== 场景3 人工复核流程（MANUAL_REVIEW → 管理员通过 → ON_SALE）=====")
    m_payload = {"categoryId": cat(), "title": f"{tag} 审核商品A", "description": "描述简短",
                 "price": 66.5, "originalPrice": 199, "conditionLevel": "LIKE_NEW",
                 "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂"}
    m_pid, m_body = publish(m_payload)
    eq(m_body.get("status"), "MANUAL_REVIEW", "最小信息商品发布后进入人工复核 MANUAL_REVIEW")
    # 管理员待复核队列应包含它
    _, pend = call("GET", "/admin/audits/pending?pageSize=50", token=a_tok)
    pend_ids = [(r.get("productId")) for r in (d(pend).get("records") or [])]
    ok(m_pid in pend_ids, "管理员待复核队列包含该商品", f"queue有{m_pid}={m_pid in pend_ids}")
    # 管理员通过
    st_app, app_body = call("POST", f"/admin/audits/{m_pid}/approve", None, token=a_tok)
    eq(st_app, 200, "管理员人工通过 HTTP=200")
    eq(d(app_body).get("productStatus"), "ON_SALE", "通过后商品状态 ON_SALE（已上架公开）")
    # 现在他人能看
    st_o2, _ = call("GET", f"/products/{m_pid}", token=o_tok)
    eq(st_o2, 200, "人工通过后商品对他人可见（200，已公开）")

    # ============ 场景4：Agent 异常流程（不确定 → 不默认通过 → 留痕 → 转人工 → 可拒绝） ============
    print("\n===== 场景4 Agent 异常流程（本地规则引擎「不确定」分支：不默认通过 → 留痕 → 转人工 → 可拒绝）=====")
    x_payload = {"categoryId": cat(), "title": f"{tag} 审核商品B", "description": "描述也很短",
                 "price": 88, "originalPrice": 200, "conditionLevel": "LIKE_NEW",
                 "tradeMethod": "FACE_TO_FACE", "tradeLocation": "西区宿舍"}
    x_pid, x_body = publish(x_payload)
    eq(x_body.get("status"), "MANUAL_REVIEW", "Agent 判定不确定 → 不默认通过，进入 MANUAL_REVIEW")
    # 不是 ON_SALE（没被偷偷放行）
    ok(x_body.get("status") != "ON_SALE", "商品未被自动放行（非 ON_SALE）")
    # 已留痕：product_audit 有 AI 行
    ai_rows = mysql_int(
        f"SELECT COUNT(*) FROM product_audit WHERE product_id={x_pid} AND audit_source='AI';")
    ok(ai_rows >= 1, "product_audit 已记录 Agent（AI 来源）审核行", f"rows={ai_rows}")
    # 管理员可调出 Agent 日志，证明 Agent 实际运行并产出结论
    _, logs = call("GET", f"/admin/audits/{x_pid}/logs", token=a_tok)
    loglist = d(logs) if isinstance(d(logs), list) else []
    ok(any((isinstance(x, dict) and x.get("result") == "MANUAL_REVIEW") for x in loglist),
       "Agent 审核日志含 MANUAL_REVIEW 结论（可追溯）")
    # 管理员可继续处理（拒绝）
    st_rej, rej_body = call("POST", f"/admin/audits/{x_pid}/reject",
                            {"comment": "信息不足，已拒绝"}, token=a_tok)
    eq(st_rej, 200, "管理员对不确定商品可人工拒绝 HTTP=200")
    eq(d(rej_body).get("productStatus"), "REJECTED", "拒绝后商品状态 REJECTED（不公开）")

    # ============ 场景5：正常交易流程（含防重发） ============
    print("\n===== 场景5 正常交易流程（发起→确认→交易中→完成→SOLD→不可再发起）=====")
    t_payload = {"categoryId": cat(), "title": f"{tag} 交易显示器", "description": "九成新显示器，校内自提",
                "price": 150, "originalPrice": 299, "conditionLevel": "LIKE_NEW",
                "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区食堂门口"}
    t_pid, _ = publish(t_payload, force_on_sale=True)
    t_conv = start_conv(t_pid, b_tok)
    _, tb = call("POST", "/trades", {"conversationId": t_conv, "productId": t_pid, "remark": "周末面交"},
                 token=b_tok)
    trade_id = d(tb).get("id")
    ok(bool(trade_id), "买家发起交易成功")
    eq(d(tb).get("status"), "PENDING", "初始状态 PENDING")
    # 卖家确认 → 交易中（只 accept 一次，断言该响应；重复 accept 会命中已确认守卫返回 data=null）
    st_acc, acc = call("POST", f"/trades/{trade_id}/accept", None, token=s_tok)
    eq(st_acc, 200, "卖家确认 HTTP=200")
    eq(d(acc).get("status"), "TRADING", "卖家确认后直接 TRADING（2026-11-18 状态机简化）")
    eq(mysql(f"SELECT status FROM product WHERE id={t_pid};"), "TRADING", "确认后商品 TRADING")
    # 2026-11-18 迭代十：完成前置 = 买家模拟支付
    call("POST", f"/trades/{trade_id}/pay", {"payMethod": "WECHAT"}, token=b_tok)
    _, comp = call("POST", f"/trades/{trade_id}/complete", None, token=b_tok)
    eq(d(comp).get("status"), "COMPLETED", "完成后 COMPLETED")
    eq(mysql(f"SELECT status FROM product WHERE id={t_pid};"), "SOLD", "完成交易后商品 SOLD")
    # 不可再次发起
    _, c2 = call("POST", "/trades", {"conversationId": t_conv, "productId": t_pid}, token=b_tok)
    eq((c2 or {}).get("code"), 409, "已售出商品不可再次发起交易（409）")
    ok(mysql_int(f"SELECT COUNT(*) FROM trade WHERE product_id={t_pid};") == 1, "该商品仅 1 笔交易（防重发）")

    # ============ 场景6：评价信誉流程（评价→信誉更新→个人中心可查） ============
    print("\n===== 场景6 评价信誉流程（互评→保存→信誉分更新→个人中心展示）=====")
    # 买家给卖家 1★ → 卖家 100-2=98
    _, rb = call("POST", "/reviews", {"tradeId": trade_id, "rating": 1, "content": "货不对板"}, token=b_tok)
    eq((rb or {}).get("code"), 200, "买家对卖家 1★ 成功")
    _, sc = call("GET", f"/users/{s_id}/credit", token=b_tok)
    eq(d(sc).get("creditScore"), 98, "卖家收到 1★ 后信誉分 100-2=98")
    eq(d(sc).get("receivedReviews"), 1, "卖家收到评价数=1")
    eq(d(sc).get("completedTrades"), 1, "卖家完成交易数=1")
    eq(round(float(d(sc).get("averageRating") or 0), 2), 1.0, "卖家平均分=1.0")
    # 卖家给买家 5★ → 买家 100+2 clamp 100
    _, rs = call("POST", "/reviews", {"tradeId": trade_id, "rating": 5, "content": "好买家"}, token=s_tok)
    eq((rs or {}).get("code"), 200, "卖家对买家 5★ 成功")
    _, bc = call("GET", f"/users/{b_id}/credit", token=s_tok)
    eq(d(bc).get("creditScore"), 100, "买家收到 5★ 后信誉分 clamp 100")
    eq(d(bc).get("goodReviews"), 1, "买家好评数=1")
    # 评价总数落库
    ok(mysql_int(f"SELECT COUNT(*) FROM review WHERE trade_id={trade_id};") == 2, "双方评价共落库 2 行")
    # 防重复评价（买家再评一次 → 409）
    _, rb2 = call("POST", "/reviews", {"tradeId": trade_id, "rating": 3}, token=b_tok)
    eq((rb2 or {}).get("code"), 409, "同一交易不可重复评价（409）")

    # ============ 场景7：权限流程 ============
    print("\n===== 场景7 权限流程（管理员接口 403/401；改他人商品 403；自改信誉分 405）=====")
    # 普通用户访问管理员接口
    st_p, _ = call("GET", "/admin/audits/pending", token=b_tok)
    eq(st_p, 403, "普通用户访问待复核队列 → 403")
    st_s, _ = call("GET", "/admin/stats/overview", token=b_tok)
    eq(st_s, 403, "普通用户访问统计接口 → 403")
    st_n, _ = call("GET", "/admin/audits/pending", token=None)
    eq(st_n, 401, "未登录访问管理员接口 → 401")
    # 用户A改用户B商品（发完整合法 payload，确保走完入参校验后命中 requireOwner 的 403，而非被 @Valid 400 截断）
    a_pid, _ = publish({"categoryId": cat(), "title": f"{tag} 越权测试", "description": "正常九成新物品低价出",
                        "price": 40, "originalPrice": 99, "conditionLevel": "LIKE_NEW",
                        "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区"}, token=s_tok)
    edit_payload = {"categoryId": cat(), "title": f"{tag} 越权测试-改", "description": "正常九成新物品低价出",
                    "price": 45, "originalPrice": 99, "conditionLevel": "LIKE_NEW",
                    "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区"}
    st_v, _ = call("PUT", f"/products/{a_pid}", edit_payload, token=o_tok)
    eq(st_v, 403, "用户A改用户B商品被拒（403）")
    # 自改信誉分不可用（P16 修复：写方法 405，不再 500）
    st_pc, _ = call("POST", f"/users/{s_id}/credit", {"creditScore": 0}, token=s_tok)
    eq(st_pc, 405, "POST 信誉接口返回 405（P16 修复，原为 500）")
    st_pu, _ = call("PUT", f"/users/{s_id}/credit", {"creditScore": 0}, token=s_tok)
    eq(st_pu, 405, "PUT 信誉接口返回 405（P16 修复，原为 500）")
    st_pg, _ = call("GET", f"/users/{s_id}/credit", token=s_tok)
    eq(st_pg, 200, "GET 信誉接口正常（200）")

    # ---------------- 清理 ----------------
    print("\n===== 清理 p16smoke* 数据 =====")
    cond = "username LIKE 'p16smoke%'"
    ids = f"(SELECT id FROM user WHERE {cond})"
    mysql(f"DELETE FROM review WHERE reviewer_id IN {ids} OR reviewee_id IN {ids};")
    mysql(f"DELETE FROM trade WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM message WHERE conversation_id IN "
          f"(SELECT id FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids});")
    mysql(f"DELETE FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM product_audit WHERE product_id IN (SELECT id FROM product WHERE user_id IN {ids});")
    mysql(f"DELETE FROM agent_audit_log WHERE product_id IN (SELECT id FROM product WHERE user_id IN {ids});")
    mysql(f"DELETE FROM product WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user_credit WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user WHERE {cond};")
    left = mysql_int(f"SELECT COUNT(*) FROM user WHERE {cond};")
    eq(left, 0, "清理后 p16smoke* 用户数")
    # 回基线核对（不含 admin 与 44 分类）
    # 2026-11-18 迭代十：基线不再写死 1（演示种子 / 用户自注册账号都是合法存量），
    # 改为"回到脚本开始前的用户数"——脚本开头已记录 user_baseline
    base_user = mysql_int("SELECT COUNT(*) FROM user;")
    ok(base_user == user_baseline, f"用户总数回到基线 {user_baseline}", f"实际 {base_user}")

    print(f"\n===== P16 场景2~7 冒烟结果：{PASS} 通过 / {FAIL} 失败 =====")
    sys.exit(0 if FAIL == 0 else 1)


if __name__ == "__main__":
    main()
