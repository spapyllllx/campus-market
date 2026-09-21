#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P7 商品审核流程 —— 联调冒烟脚本（scripts/p7_smoke.py）。

用途：真实启动后端（8081）后运行，走 HTTP 验证 P7 同步审核链路与开工指令的验收点，
跑完自动清理测试数据（含 product_audit 审核记录）。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p7_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p7smoke 前缀（P7 约定）；
- P7 行为（参数 A 同步审核）：发布 / 编辑 / 重新申请上架直接落终态
  （ON_SALE / REJECTED / MANUAL_REVIEW），HTTP 层观察不到待审核中间态；
- 「审核记录有没有落库」一律回库核对真值（sql_scalar / sql_int）；
- 审核器异常降级路径无法用内容触发（P7 规则引擎是纯内存计算、不会失败），
  由后端 AuditDegradationTest 用 mock 覆盖，本脚本不重复；
- 只有"人造待审核态"一处需要直接改库（P7 起正常链路不会停在 PENDING_REVIEW，
  该改库点已登记待 P11 替换），其余全部走真实 HTTP 接口。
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


def anonymous_get(path, expect_http=None):
    return call("GET", path, token=None, expect_http=expect_http)


def q(base_path, **params):
    clean = {k: v for k, v in params.items() if v is not None and v != ""}
    if not clean:
        return base_path
    return base_path + "?" + urllib.parse.urlencode(clean)


def _mysql_run(args):
    """跑一条 mysql 命令，返回 (returncode, stdout, stderr)。

    注意不能用 subprocess 的 text=True：Windows 上它按系统区域（GBK）解码，
    而 mysql 客户端输出的是 UTF-8 —— 中文会被解成乱码，任何涉及中文的断言都会假失败
    （本轮实测踩坑：product_title 快照断言因此挂掉）。这里统一拿 bytes 再显式 UTF-8 解码。
    """
    result = subprocess.run(
        ["docker", "exec", "campus-market-mysql", "mysql",
         "-ucampus_app", f"-p{os.environ.get('DB_PASSWORD', '')}", "--default-character-set=utf8mb4",
         "campus_market"] + args,
        capture_output=True)
    return result.returncode, (result.stdout or b"").decode("utf-8", errors="replace"), \
        (result.stderr or b"").decode("utf-8", errors="replace")


def sql(statement):
    code, _, err = _mysql_run(["-e", statement])
    if code != 0:
        print(f"[警告] SQL 执行失败（returncode={code}）：{err.strip()}")
    return code == 0


def sql_scalar(statement):
    code, out, err = _mysql_run(["-N", "-e", statement])
    if code != 0:
        print(f"[警告] SQL 查询失败：{err.strip()}")
        return None
    lines = out.strip().splitlines()
    return lines[0] if lines else None


def sql_int(statement):
    value = sql_scalar(statement)
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


def ids_of(page):
    return sorted(int(item["id"]) for item in (page or {}).get("data", {}).get("records") or [])


def main():
    admin_password = os.environ.get("CAMPUS_ADMIN_PASSWORD")
    if not admin_password:
        print("错误：CAMPUS_ADMIN_PASSWORD 未设置，请先 source scripts/dev-env.sh")
        sys.exit(2)

    stamp = str(int(time.time()))[-6:]
    owner = "p7smoke" + stamp          # 商品所有者
    other = "p7smoke" + stamp + "b"    # 他人视角
    pwd = "Test@123456"
    tag = "P7SMK" + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname}, expect_http=200)
        _, body = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
        return (body or {}).get("data", {}).get("token")

    # ---------------- 准备 ----------------
    owner_token = register_and_login(owner, "P7冒烟所有者")
    other_token = register_and_login(other, "P7冒烟他人")
    check(all([owner_token, other_token]), "两个用户注册并登录")

    _, body = call("POST", "/auth/login",
                   {"username": os.environ.get("CAMPUS_ADMIN_USERNAME", "admin"),
                    "password": admin_password}, expect_http=200)
    admin_token = (body or {}).get("data", {}).get("token")
    check(bool(admin_token), "管理员登录")

    _, body = anonymous_get("/categories/tree", expect_http=200)
    child_a = None
    for node in (body or {}).get("data") or []:
        children = node.get("children") or []
        if children:
            child_a = children[0].get("id")
            break
    check(bool(child_a), "从公开分类树取到二级分类")

    # ---------------- ① 发布即同步审核：三分支 ----------------
    print("\n---- ① 发布即同步审核（干净 → PASS → ON_SALE）----")
    clean_payload = {"categoryId": child_a, "title": f"{tag} 干净的机械键盘",
                     "description": "P7 冒烟测试商品：干净的机械键盘，九成新，无拆修，当面交易",
                     "price": 150, "originalPrice": 299,
                     "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                     "tradeLocation": "东区食堂门口"}
    _, body = call("POST", "/products", clean_payload, token=owner_token, expect_http=200)
    clean_vo = (body or {}).get("data") or {}
    clean_id = clean_vo.get("id")
    check(clean_vo.get("status") == "ON_SALE", "干净内容发布直接落 ON_SALE", detail=str(clean_vo.get("status")))
    check(clean_vo.get("statusLabel") == "在售", "回显带中文状态文案", detail=str(clean_vo.get("statusLabel")))
    check(sql_scalar(f"SELECT status FROM product WHERE id={clean_id};") == "ON_SALE",
          "库中状态为 ON_SALE（回库核对真值）")
    check(sql_scalar(f"SELECT publish_time IS NOT NULL FROM product WHERE id={clean_id};") == "1",
          "PASS 落终态写入了 publish_time（回库核对真值）")

    print("\n---- ② 违禁词 → REJECT，商品不公开 ----")
    bad_payload = dict(clean_payload, title=f"{tag} 代写论文服务")
    _, body = call("POST", "/products", bad_payload, token=owner_token, expect_http=200)
    bad_vo = (body or {}).get("data") or {}
    bad_id = bad_vo.get("id")
    check(bad_vo.get("status") == "REJECTED", "命中违禁词被拒", detail=str(bad_vo.get("status")))
    check("违禁词" in str(bad_vo.get("rejectReason") or ""),
          "拒绝原因写明违禁词", detail=str(bad_vo.get("rejectReason")))
    check(sql_scalar(f"SELECT status FROM product WHERE id={bad_id};") == "REJECTED",
          "库中状态为 REJECTED（回库核对真值）")

    print("\n---- ③ 空描述 + 无图 → MANUAL_REVIEW（转人工，不是拒绝）----")
    manual_payload = dict(clean_payload, title=f"{tag} 待人工确认的商品", description="")
    _, body = call("POST", "/products", manual_payload, token=owner_token, expect_http=200)
    manual_vo = (body or {}).get("data") or {}
    manual_id = manual_vo.get("id")
    check(manual_vo.get("status") == "MANUAL_REVIEW", "中等风险转人工复核", detail=str(manual_vo.get("status")))
    check(sql_scalar(f"SELECT reject_reason IS NULL FROM product WHERE id={manual_id};") == "1",
          "转人工不写 reject_reason（回库核对真值）")

    print("\n---- ④ 提示语随审核结论变化（前端展示后端原文的依据）----")
    _, body_on = call("POST", "/products", clean_payload, token=owner_token, expect_http=200)
    msg_on = (body_on or {}).get("message")
    _, body_rj = call("POST", "/products", bad_payload, token=owner_token, expect_http=200)
    msg_rj = (body_rj or {}).get("message")
    _, body_mr = call("POST", "/products", manual_payload, token=owner_token, expect_http=200)
    msg_mr = (body_mr or {}).get("message")
    check(bool(msg_on and msg_rj and msg_mr), "三种结论都有提示语",
          detail=f"{msg_on!r} / {msg_rj!r} / {msg_mr!r}")
    check(len({msg_on, msg_rj, msg_mr}) == 3, "三种结论的提示语各不相同")
    # 上面顺手多发的三件商品记下来，清理时一并删
    extra_ids = [((body_on or {}).get("data") or {}).get("id"),
                 ((body_rj or {}).get("data") or {}).get("id"),
                 ((body_mr or {}).get("data") or {}).get("id")]

    # ---------------- ⑤ 公开可见性 ----------------
    print("\n---- ⑤ 只有审核通过的商品进公开市场（总指令第八条）----")
    _, body = anonymous_get(q("/products", keyword=tag, pageSize=50), expect_http=200)
    public_ids = ids_of(body)
    check(clean_id in public_ids, "PASS 商品出现在公开列表", detail=str(public_ids))
    check(bad_id not in public_ids and manual_id not in public_ids,
          "REJECTED / MANUAL_REVIEW 不出现在公开列表")
    call("GET", f"/products/{bad_id}", token=other_token, expect_http=403)
    call("GET", f"/products/{manual_id}", token=other_token, expect_http=403)
    print("       └─ 他人访问被拒 / 转人工商品详情：403")
    call("GET", f"/products/{clean_id}", token=other_token, expect_http=200)
    print("       └─ 他人访问在售商品详情：200")
    # rejectReason 只对所有者可见（参数 E）：他人详情 403 根本拿不到 VO；
    # 所有者的"我的商品"列表必须带拒绝原因
    _, body = call("GET", q("/products/my", pageSize=50), token=owner_token, expect_http=200)
    mine = {int(item["id"]): item for item in (body or {}).get("data", {}).get("records") or []}
    check("违禁词" in str((mine.get(bad_id) or {}).get("rejectReason") or ""),
          "所有者在「我的商品」能看到拒绝原因")

    # ---------------- ⑥ 审核留痕 + audits 接口 ----------------
    print("\n---- ⑥ 一次审核一行 product_audit，编辑重审累积 ----")
    check(sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={clean_id};") == 1,
          "发布后恰好 1 行审核记录（回库核对真值）")
    row = sql_scalar(f"SELECT CONCAT(audit_result,'/',audit_source,'/',manual_reviewed) FROM product_audit "
                     f"WHERE product_id={clean_id} ORDER BY id DESC LIMIT 1;")
    check(row == "PASS/AI/0", "记录为 PASS/AI 且未人工复核", detail=str(row))
    check(sql_scalar(f"SELECT final_result IS NULL FROM product_audit WHERE product_id={clean_id};") == "1",
          "final_result 留给 P9 回填（现为 NULL）")

    edited_payload = dict(clean_payload, title=f"{tag} 干净的机械键盘（改价）", price=120)
    _, body = call("PUT", f"/products/{clean_id}", edited_payload, token=owner_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("status") == "ON_SALE", "编辑重审通过回到在售")
    check(sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={clean_id};") == 2,
          "编辑重审后累积 2 行（参数 D：不做限流，回库核对真值）")
    check(sql_scalar(f"SELECT product_title FROM product_audit WHERE product_id={clean_id} "
                     f"ORDER BY id DESC LIMIT 1;").endswith("（改价）"),
          "最新记录带编辑后的商品名称快照")

    print("\n---- ⑦ 审核记录接口：仅所有者可查 ----")
    call("GET", f"/products/{clean_id}/audits", token=None, expect_http=401)
    call("GET", f"/products/{clean_id}/audits", token=other_token, expect_http=403)
    print("       └─ 未登录 401 / 他人 403")
    _, body = call("GET", f"/products/{clean_id}/audits", token=owner_token, expect_http=200)
    records = (body or {}).get("data") or []
    check(len(records) == 2, "所有者查到 2 条审核记录", detail=str(len(records)))
    check(records and records[0].get("productTitle", "").endswith("（改价）"),
          "按时间倒序，最新在前")
    check(bool(records and records[0].get("auditResultLabel") and records[0].get("auditSourceLabel")),
          "结论与来源都带可读文案（总指令第二十七条）")
    check(records and records[0].get("agentVersion") == "rule-engine-v1",
          "带审核器版本号", detail=str(records[0].get("agentVersion") if records else None))

    # ---------------- ⑧ 下架 / 重新申请上架的重审 ----------------
    print("\n---- ⑧ 下架不触发审核；重新申请上架触发重审 ----")
    check(sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={clean_id};") == 2,
          "下架前记录数为 2")
    call("PUT", f"/products/{clean_id}/status", {"status": "OFF_SHELF"}, token=owner_token, expect_http=200)
    check(sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={clean_id};") == 2,
          "下架是卖家自主动作，不产生新审核记录")
    _, body = call("PUT", f"/products/{clean_id}/status", {"status": "PENDING_REVIEW"},
                   token=owner_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("status") == "ON_SALE",
          "重新申请上架重审通过直接落 ON_SALE", detail=str(((body or {}).get("data") or {}).get("status")))
    check(sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={clean_id};") == 3,
          "重新申请产生第 3 行审核记录（回库核对真值）")
    call("PUT", f"/products/{clean_id}/status", {"status": "PENDING_REVIEW"},
         token=owner_token, expect_http=400)
    print("       └─ 在售商品不允许直接送审：400（审核入口全系统只有审核链路一处）")

    # ---------------- ⑨ 拒绝后修改重新提交（用户自救链路） ----------------
    print("\n---- ⑨ 被拒商品修改后重新提交：重审通过 + 拒绝原因清空 ----")
    fixed_payload = dict(clean_payload, title=f"{tag} 二手的机械键盘",
                         description="P7 冒烟测试商品：二手的机械键盘，九成新，无拆修，当面交易")
    _, body = call("PUT", f"/products/{bad_id}", fixed_payload, token=owner_token, expect_http=200)
    fixed_vo = (body or {}).get("data") or {}
    check(fixed_vo.get("status") == "ON_SALE", "去掉违禁词后重审通过", detail=str(fixed_vo.get("status")))
    check(sql_scalar(f"SELECT reject_reason IS NULL FROM product WHERE id={bad_id};") == "1",
          "历史拒绝原因被清空（回库核对真值）")

    # ---------------- ⑩ 未审核不公开（人造待审核态，待 P11 替换） ----------------
    print("\n---- ⑩ 人造 PENDING_REVIEW 态不进公开列表（登记待 P11 替换）----")
    sql("UPDATE product SET status='PENDING_REVIEW' WHERE id=%d;" % clean_id)
    _, body = anonymous_get(q("/products", keyword=tag, pageSize=50), expect_http=200)
    check(clean_id not in ids_of(body), "待审核态不出现在公开列表")
    call("GET", f"/products/{clean_id}", token=other_token, expect_http=403)
    print("       └─ 他人访问待审核商品详情：403")
    sql("UPDATE product SET status='ON_SALE' WHERE id=%d;" % clean_id)

    # ---------------- 清理 ----------------
    sql("DELETE FROM product WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p7smoke%');"
        "DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p7smoke%');"
        "DELETE FROM user WHERE username LIKE 'p7smoke%';")
    left = sql_int("SELECT COUNT(*) FROM product_audit pa LEFT JOIN product p ON pa.product_id=p.id "
                   "WHERE p.id IS NULL;")
    check(left == 0, "审核记录随商品级联清理，无孤儿行", detail=f"孤儿行 {left}")
    print("\n清理完成：冒烟用户、商品与审核记录已删除")

    print(f"\n===== 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
