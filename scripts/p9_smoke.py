#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P9 管理员审核工作台与人工复核 —— 联调冒烟脚本（scripts/p9_smoke.py）。

用途：真实启动后端（8081，默认 provider=rule-engine）后运行，走 HTTP 验证 P9 的
五个 admin 接口与人工复核落库链路（接口契约 §8.8），跑完自动清理测试数据。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p9_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p9smoke 前缀（P9 约定）；
- 待复核数据**走真实链路**造：发布「空描述 + 无图」→ 规则引擎 40 分 → MANUAL_REVIEW
  （p8_smoke 已验证此路径），而不是直接改库；
- 8081 上若有旧代码残留服务，第 ① 步的指纹检查会直接失败并给出提示
  （旧代码没有 /admin/audits/**，匿名请求会得到 404 而不是 401）。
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
    except urllib.error.HTTPError as e:
        status = e.code
        raw = e.read()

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
    return status, parsed


def _mysql_run(args):
    """跑一条 mysql 命令，返回 (returncode, stdout, stderr)。

    不用 subprocess 的 text=True：Windows 上它按 GBK 解码而 mysql 输出 UTF-8，
    中文断言会假失败（P7 实测踩坑）。统一拿 bytes 再显式 UTF-8 解码。
    """
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "--default-character-set=utf8mb4",
         "campus_market"] + args,
        capture_output=True)
    return result.returncode, (result.stdout or b"").decode("utf-8", errors="replace"), \
        (result.stderr or b"").decode("utf-8", errors="replace")


def sql_scalar(statement):
    code, out, err = _mysql_run(["-N", "-e", statement])
    if code != 0:
        print(f"[警告] SQL 查询失败：{err.strip()}")
        return None
    lines = out.strip().splitlines()
    return lines[0] if lines else None


def sql(statement):
    """执行一条写语句（DELETE 等），失败时打印警告。"""
    sql_scalar(statement)


def sql_int(statement):
    value = sql_scalar(statement)
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def main():
    admin_password = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_password:
        print("错误：CAMPUS_ADMIN_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    owner = "p9smoke" + stamp          # 商品所有者（发布待复核商品）
    other = "p9smoke" + stamp + "b"    # 他人视角（越权检查）
    pwd = "Test@123456"
    tag = "P9SMK" + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname}, expect_http=200)
        _, body = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
        return (body or {}).get("data", {}).get("token")

    # ---------------- 准备 ----------------
    # 指纹：旧代码（P8 及以前）没有 /admin/audits/**，匿名请求会 404；新代码的 /admin/** 一律 401。
    status, _ = call("GET", "/admin/audits/pending", token=None)
    if status == 404:
        print("[致命] /api/admin/audits/pending 返回 404 —— 8081 上跑的是 P8 及更早的旧代码。"
              "请杀掉旧进程、用当前代码重启后端后再跑（P7 纪要陷阱 5）。")
        sys.exit(3)
    check(status == 401, "指纹检查：新接口存在（匿名 → 401，而非 404）", detail=str(status))

    owner_token = register_and_login(owner, "P9冒烟所有者")
    other_token = register_and_login(other, "P9冒烟他人")
    check(all([owner_token, other_token]), "两个用户注册并登录")

    _, body = call("POST", "/auth/login",
                   {"username": os.environ.get("CAMPUS_ADMIN_USERNAME", "admin"),
                    "password": admin_password}, expect_http=200)
    admin_token = (body or {}).get("data", {}).get("token")
    check(bool(admin_token), "管理员登录")
    admin_id = sql_scalar("SELECT id FROM user WHERE username = 'admin';")

    _, body = call("GET", "/categories/tree", token=None, expect_http=200)
    child_a = None
    for node in (body or {}).get("data") or []:
        children = node.get("children") or []
        if children:
            child_a = children[0].get("id")
            break
    check(bool(child_a), "从公开分类树取到二级分类")

    # 空描述 + 无图 → INCOMPLETE_INFO(20) + NO_IMAGE(20) = 40 分 → MANUAL_REVIEW
    def manual_payload(title):
        return {"categoryId": child_a, "title": title, "description": "",
                "price": 88, "originalPrice": 199,
                "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                "tradeLocation": "东区食堂门口"}

    product_ids = []

    # ---------------- ① 真实链路造待复核数据 ----------------
    print("\n---- ① 发布「空描述+无图」→ MANUAL_REVIEW（真实链路造数）----")
    title_a = f"{tag} 待复核商品A"
    _, body = call("POST", "/products", manual_payload(title_a), token=owner_token, expect_http=200)
    vo_a = (body or {}).get("data") or {}
    id_a = vo_a.get("id")
    product_ids.append(id_a)
    check(vo_a.get("status") == "MANUAL_REVIEW", "中等风险发布即转人工复核", detail=str(vo_a.get("status")))

    # ---------------- ② 待复核队列 ----------------
    print("\n---- ② GET /admin/audits/pending：队列内容与权限 ----")
    _, body = call("GET", f"/admin/audits/pending?pageNum=1&pageSize=50&keyword={urllib.parse.quote(title_a)}",
                   token=admin_token, expect_http=200)
    item = None
    for row in ((body or {}).get("data") or {}).get("records") or []:
        if row.get("productId") == id_a:
            item = row
            break
    check(item is not None, "待复核队列包含刚转人工的商品")
    if item:
        check(item.get("status") == "MANUAL_REVIEW" and item.get("statusLabel") == "人工复核中",
              "商品状态与中文文案成对返回")
        check(item.get("auditResult") == "MANUAL_REVIEW" and item.get("auditSource") == "AI",
              "最近一次审核结论/来源正确（AI → MANUAL_REVIEW）")
        check(isinstance(item.get("riskScore"), int) and 30 <= item["riskScore"] <= 69,
              "风险分落在 30~69（回库/接口双核对）", detail=str(item.get("riskScore")))
        check(item.get("riskLevel") == "MEDIUM" and item.get("riskLevelLabel") == "中风险",
              "风险等级与文案成对返回")
        check("INCOMPLETE_INFO" in (item.get("riskTypes") or [])
              and "NO_IMAGE" in (item.get("riskTypes") or []),
              "风险类型含 INCOMPLETE_INFO 与 NO_IMAGE", detail=str(item.get("riskTypes")))
        check(bool(item.get("reasons")), "带可解释的审核原因", detail=str(item.get("reasons")))
        check(item.get("agentVersion") == "rule-engine-v1", "带审核器版本号（默认 provider）")
        check(item.get("success") == 1 and item.get("durationMs") is not None,
              "带调用成功标记与耗时")
        check(item.get("sellerNickname") == "P9冒烟所有者", "带卖家昵称")
        check(item.get("sellerCreditScore") == 100, "带卖家信誉分（默认 100）",
              detail=str(item.get("sellerCreditScore")))
        check(bool(item.get("categoryName")), "带分类名")

    # 关键词筛选真的生效
    _, body = call("GET", f"/admin/audits/pending?pageNum=1&pageSize=50&keyword={tag}NOPE",
                   token=admin_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("total") == 0, "不匹配的关键词返回空页")

    # 权限：普通用户 403、未登录 401
    call("GET", "/admin/audits/pending", token=other_token, expect_http=403)
    call("GET", "/admin/audits/history", token=other_token, expect_http=403)
    call("GET", "/admin/audits/pending", token=None, expect_http=401)

    # ---------------- ③ Agent 日志（只读追溯） ----------------
    print("\n---- ③ GET /admin/audits/{id}/logs：Agent 调用记录 ----")
    _, body = call("GET", f"/admin/audits/{id_a}/logs", token=admin_token, expect_http=200)
    logs = (body or {}).get("data") or []
    check(len(logs) == 1, "发布触发一次审核，应有 1 条 Agent 日志", detail=str(len(logs)))
    if logs:
        log0 = logs[0]
        check(log0.get("result") == "MANUAL_REVIEW" and log0.get("agentVersion") == "rule-engine-v1",
              "日志结论与版本号正确")
        check(log0.get("rawOutput") is None, "规则引擎的 raw_output 为 null（AI 版才有原文）")
        check(log0.get("success") == 1 and isinstance(log0.get("riskScore"), int),
              "日志带成功标记与风险分")
    call("GET", f"/admin/audits/{id_a}/logs", token=other_token, expect_http=403)
    call("GET", "/admin/audits/99999999/logs", token=admin_token, expect_http=410)

    # ---------------- ④ 人工通过 ----------------
    print("\n---- ④ POST /admin/audits/{id}/approve：人工通过 ----")
    logs_before = sql_int(f"SELECT COUNT(*) FROM agent_audit_log WHERE product_id={id_a};")
    reason_ok = "人工核对：描述缺失但商品合规，予以放行"
    status, body = call("POST", f"/admin/audits/{id_a}/approve",
                        {"comment": reason_ok}, token=admin_token, expect_http=200)
    check((body or {}).get("message") == "已人工复核通过，商品已上架到公开市场",
          "提示文案由后端给出", detail=str((body or {}).get("message")))
    result = ((body or {}).get("data") or {})
    check(result.get("productStatus") == "ON_SALE" and result.get("productStatusLabel") == "在售",
          "人工通过 → 在售")
    check(result.get("finalResult") == "PASS" and result.get("manualReviewed") == 1,
          "返回终裁结论 PASS + 已人工复核")
    check(str(result.get("reviewerId")) == str(admin_id), "返回的复核人是当前管理员",
          detail=f"{result.get('reviewerId')} vs {admin_id}")
    record_id = result.get("auditRecordId")
    check(bool(record_id), "返回新落的 product_audit 行 id")

    check(sql_scalar(f"SELECT status FROM product WHERE id={id_a};") == "ON_SALE",
          "回库：product.status = ON_SALE")
    check(sql_scalar(f"SELECT publish_time IS NOT NULL FROM product WHERE id={id_a};") == "1",
          "回库：publish_time 已写（复用 PASS 分支落终态写法）")
    check(sql_scalar(f"SELECT reject_reason IS NULL FROM product WHERE id={id_a};") == "1",
          "回库：reject_reason 被清空")

    check(sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={id_a};") == 2,
          "回库：product_audit 累积 2 行（AI 行 + 人工行）")
    check(sql_scalar(f"SELECT audit_result FROM product_audit WHERE product_id={id_a} "
                     f"AND audit_source='MANUAL';") == "PASS",
          "回库：人工行 audit_result = PASS")
    check(sql_scalar(f"SELECT final_result FROM product_audit WHERE product_id={id_a} "
                     f"AND audit_source='MANUAL';") == "PASS",
          "回库：final_result 落在人工行上")
    check(sql_scalar(f"SELECT manual_reviewed FROM product_audit WHERE product_id={id_a} "
                     f"AND audit_source='MANUAL';") == "1",
          "回库：人工行 manual_reviewed = 1")
    check(str(sql_scalar(f"SELECT reviewer_id FROM product_audit WHERE product_id={id_a} "
                         f"AND audit_source='MANUAL';")) == str(admin_id),
          "回库：reviewer_id = 当前管理员")
    check((sql_scalar(f"SELECT audit_comment FROM product_audit WHERE product_id={id_a} "
                      f"AND audit_source='MANUAL';") or "").startswith("人工复核通过："),
          "回库：人工意见带「人工复核通过：」前缀（回库核对中文真值）")
    check(str(sql_scalar(f"SELECT id FROM product_audit WHERE product_id={id_a} "
                         f"AND audit_source='MANUAL';")) == str(record_id),
          "接口返回的 auditRecordId 就是库中那一行")
    check(sql_scalar(f"SELECT manual_reviewed FROM product_audit WHERE product_id={id_a} "
                     f"AND audit_source='AI';") == "1",
          "回库：原 AI 行被标记已经过人工复核")
    check(sql_scalar(f"SELECT final_result IS NULL FROM product_audit WHERE product_id={id_a} "
                     f"AND audit_source='AI';") == "1",
          "回库：原 AI 行 final_result 保持 NULL（不改写 AI 结论）")
    check(sql_int(f"SELECT COUNT(*) FROM agent_audit_log WHERE product_id={id_a};") == logs_before,
          "人工复核不写 agent_audit_log（§6.12 语义）")

    # 可见性：进公开市场；且不再留在待复核队列
    _, body = call("GET", f"/products?pageNum=1&pageSize=50&keyword={urllib.parse.quote(title_a)}",
                   token=None, expect_http=200)
    records = ((body or {}).get("data") or {}).get("records") or []
    check(any(r.get("id") == id_a for r in records), "人工通过后商品出现在公开列表")
    _, body = call("GET", f"/admin/audits/pending?pageNum=1&pageSize=50&keyword={urllib.parse.quote(title_a)}",
                   token=admin_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("total") == 0, "已复核商品不再出现在待复核队列")

    # ---------------- ⑤ 人工拒绝 ----------------
    print("\n---- ⑤ POST /admin/audits/{id}/reject：人工拒绝 ----")
    title_b = f"{tag} 待复核商品B"
    _, body = call("POST", "/products", manual_payload(title_b), token=owner_token, expect_http=200)
    vo_b = (body or {}).get("data") or {}
    id_b = vo_b.get("id")
    product_ids.append(id_b)
    check(vo_b.get("status") == "MANUAL_REVIEW", "第二个商品同样转人工复核")

    call("POST", f"/admin/audits/{id_b}/reject", {}, token=admin_token, expect_http=400)
    call("POST", f"/admin/audits/{id_b}/reject", {"comment": "   "}, token=admin_token, expect_http=400)

    reason_bad = "人工复核：描述缺失且无实物图，无法确认来源，请补充后重新提交"
    _, body = call("POST", f"/admin/audits/{id_b}/reject", {"comment": reason_bad},
                   token=admin_token, expect_http=200)
    check((body or {}).get("message") == "已人工复核拒绝，商品未通过审核",
          "拒绝提示文案由后端给出", detail=str((body or {}).get("message")))
    result_b = ((body or {}).get("data") or {})
    check(result_b.get("productStatus") == "REJECTED" and result_b.get("finalResult") == "REJECT",
          "人工拒绝 → REJECTED + 终裁 REJECT")
    check(sql_scalar(f"SELECT status FROM product WHERE id={id_b};") == "REJECTED",
          "回库：product.status = REJECTED")
    check(sql_scalar(f"SELECT reject_reason FROM product WHERE id={id_b};") == reason_bad,
          "回库：reject_reason = 管理员填写的复核意见原文（回库核对中文真值）")
    check(sql_scalar(f"SELECT audit_comment FROM product_audit WHERE product_id={id_b} "
                     f"AND audit_source='MANUAL';") == "人工复核拒绝：" + reason_bad,
          "回库：人工意见 = 「人工复核拒绝：<原文>」")
    check(sql_scalar(f"SELECT final_result FROM product_audit WHERE product_id={id_b} "
                     f"AND audit_source='MANUAL';") == "REJECT",
          "回库：人工行 final_result = REJECT")

    # 卖家侧看得到拒绝原因；不公开
    _, body = call("GET", "/products/my?pageNum=1&pageSize=50", token=owner_token, expect_http=200)
    mine = next((r for r in ((body or {}).get("data") or {}).get("records") or []
                 if r.get("id") == id_b), None)
    check(mine is not None and mine.get("rejectReason") == reason_bad,
          "卖家「我的商品」能看到复核意见原文")
    call("GET", f"/products/{id_b}", token=other_token, expect_http=403)
    _, body = call("GET", f"/products?pageNum=1&pageSize=50&keyword={urllib.parse.quote(title_b)}",
                   token=None, expect_http=200)
    check(((body or {}).get("data") or {}).get("total") == 0, "被拒商品不进入公开列表")

    # ---------------- ⑥ 非法流转与角色守卫 ----------------
    print("\n---- ⑥ 非法流转 / 不存在 / 越权 ----")
    call("POST", f"/admin/audits/{id_a}/approve", {"comment": "重复复核"}, token=admin_token, expect_http=409)
    call("POST", f"/admin/audits/{id_a}/reject", {"comment": "重复复核"}, token=admin_token, expect_http=409)
    check(sql_scalar(f"SELECT status FROM product WHERE id={id_a};") == "ON_SALE",
          "非法流转被拒后商品状态未被改坏")
    call("POST", "/admin/audits/99999999/approve", {}, token=admin_token, expect_http=410)
    call("POST", f"/admin/audits/{id_b}/approve", {"comment": "越权尝试"}, token=other_token, expect_http=403)
    call("POST", f"/admin/audits/{id_b}/approve", {}, token=None, expect_http=401)

    # ---------------- ⑦ audits 放宽管理员 ----------------
    print("\n---- ⑦ GET /products/{id}/audits：管理员放宽（P9）----")
    call("GET", f"/products/{id_a}/audits", token=admin_token, expect_http=200)
    call("GET", f"/products/{id_a}/audits", token=owner_token, expect_http=200)
    call("GET", f"/products/{id_a}/audits", token=other_token, expect_http=403)
    call("GET", f"/products/{id_a}/audits", token=None, expect_http=401)

    # ---------------- ⑧ 审核历史 ----------------
    print("\n---- ⑧ GET /admin/audits/history：审核历史筛选 ----")
    _, body = call("GET", "/admin/audits/history?pageNum=1&pageSize=50&auditSource=MANUAL&manualReviewed=1",
                   token=admin_token, expect_http=200)
    history = ((body or {}).get("data") or {}).get("records") or []
    hit = next((r for r in history if r.get("productId") == id_a), None)
    check(hit is not None, "审核历史含已人工复核的行")
    if hit:
        check(hit.get("auditSourceLabel") == "人工审核" and hit.get("finalResult") == "PASS",
              "历史行的来源/终裁正确")
        check(bool(hit.get("reviewerNickname")), "历史行带复核人昵称", detail=str(hit.get("reviewerNickname")))
    _, body = call("GET", f"/admin/audits/history?pageNum=1&pageSize=50&keyword={urllib.parse.quote(title_a)}",
                   token=admin_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("total") >= 1, "按名称快照关键词能搜到审核历史")

    # ---------------- 清理 ----------------
    print("\n---- 清理 ----")
    id_list = ",".join(str(i) for i in product_ids if i)
    if id_list:
        sql(f"DELETE FROM product WHERE id IN ({id_list});")
    # 兜底：清掉历史失败运行残留的 p9smoke 商品（避免 FK 卡住用户删除）
    sql("DELETE FROM product WHERE title LIKE 'P9SMK%';")
    sql("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p9smoke%');")
    sql("DELETE FROM user WHERE username LIKE 'p9smoke%';")
    left_users = sql_int("SELECT COUNT(*) FROM user WHERE username LIKE 'p9smoke%';") or 0
    left_products = sql_int("SELECT COUNT(*) FROM product WHERE title LIKE 'P9SMK%';") or 0
    left_audits = sql_int("SELECT COUNT(*) FROM product_audit WHERE product_title LIKE 'P9SMK%';") or 0
    left_logs = sql_int("SELECT COUNT(*) FROM agent_audit_log "
                        "WHERE product_id NOT IN (SELECT id FROM product);") or 0
    check(left_users == 0, "p9smoke 用户清理干净", detail=str(left_users))
    check(left_products == 0, "p9smoke 商品清理干净", detail=str(left_products))
    check(left_audits == 0, "product_audit 无残留（级联）", detail=str(left_audits))
    check(left_logs == 0, "agent_audit_log 无孤儿行（级联）", detail=str(left_logs))
    check(sql_int("SELECT COUNT(*) FROM product_audit WHERE manual_reviewed=1 "
                  "AND product_id NOT IN (SELECT id FROM product);") == 0,
          "人工复核行无孤儿（manual_reviewed=1 全量核对）")

    print(f"\n===== P9 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
