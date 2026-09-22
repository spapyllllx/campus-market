#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
P8 商品审核 Agent —— 联调冒烟脚本（scripts/p8_smoke.py）。

用途：真实启动后端（8081，默认 provider=rule-engine）后运行，走 HTTP 验证 P8 的
agent_audit_log 落库链路与开工指令的验收点，跑完自动清理测试数据。

用法（Git Bash，项目根目录）：
    source scripts/dev-env.sh
    cd backend && mvn spring-boot:run     # 另开一个终端
    python scripts/p8_smoke.py

说明：
- 用 urllib 标准库，显式禁用环境代理（本机 http_proxy 会给 localhost 返回假 502）；
- 测试数据统一 p8smoke 前缀（P8 约定）；
- **provider=rule-engine 下**验证：每次审核落一行 agent_audit_log（success=1、
  agent_version=rule-engine-v1、raw_output 为 NULL、reasons 为 JSON 数组字符串、
  duration_ms 有值），且与 product_audit 一一对应；
- AI 版实现（provider=ai）的行为由后端 AiAuditProviderIntegrationTest 用 stub AI 端点覆盖
  （PASS/REJECT 低分抬 80/非法 JSON 降级/超时降级四场景），本脚本不打真实 AI、不切 provider；
- 8081 上若有旧代码残留服务，第一个 agent_audit_log 断言会失败——它就是新旧代码的指纹
  （旧代码不写这张表，见 P7 纪要陷阱 5 / P8 开工指令 §七 第 7 条）。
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
    owner = "p8smoke" + stamp          # 商品所有者
    other = "p8smoke" + stamp + "b"    # 他人视角
    pwd = "Test@123456"
    tag = "P8SMK" + stamp

    def register_and_login(username, nickname):
        call("POST", "/auth/register",
             {"username": username, "password": pwd, "nickname": nickname}, expect_http=200)
        _, body = call("POST", "/auth/login", {"username": username, "password": pwd}, expect_http=200)
        return (body or {}).get("data", {}).get("token")

    # ---------------- 准备 ----------------
    owner_token = register_and_login(owner, "P8冒烟所有者")
    other_token = register_and_login(other, "P8冒烟他人")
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

    clean_payload = {"categoryId": child_a, "title": f"{tag} 干净的机械键盘",
                     "description": "P8 冒烟测试商品：干净的机械键盘，九成新，无拆修，当面交易",
                     "price": 150, "originalPrice": 299,
                     "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE",
                     "tradeLocation": "东区食堂门口"}

    product_ids = []

    # ---------------- ① 干净 → PASS：agent_audit_log 落一行（P8 核心指纹） ----------------
    print("\n---- ① 干净内容 → PASS：agent_audit_log 落一行（新旧代码指纹）----")
    _, body = call("POST", "/products", clean_payload, token=owner_token, expect_http=200)
    clean_vo = (body or {}).get("data") or {}
    clean_id = clean_vo.get("id")
    product_ids.append(clean_id)
    check(clean_vo.get("status") == "ON_SALE", "干净内容发布直接落 ON_SALE", detail=str(clean_vo.get("status")))

    agent_cnt = sql_int(f"SELECT COUNT(*) FROM agent_audit_log WHERE product_id={clean_id};")
    if agent_cnt is None:
        print("[致命] agent_audit_log 查询失败——若 8081 上是 P7 旧代码残留服务，"
              "它不写这张表。请杀掉旧进程重启后再跑（P7 纪要陷阱 5）。")
        sys.exit(3)
    check(agent_cnt == 1, "每次审核落一行 agent_audit_log（P8 指纹，旧代码为 0）", detail=str(agent_cnt))
    check(sql_scalar(f"SELECT success FROM agent_audit_log WHERE product_id={clean_id};") == "1",
          "成功调用 success=1")
    check(sql_scalar(f"SELECT result FROM agent_audit_log WHERE product_id={clean_id};") == "PASS",
          "result=PASS 与审核结论一致")
    check(sql_scalar(f"SELECT agent_version FROM agent_audit_log WHERE product_id={clean_id};") == "rule-engine-v1",
          "agent_version=rule-engine-v1（默认 provider）")
    check(sql_scalar(f"SELECT raw_output FROM agent_audit_log WHERE product_id={clean_id};") == "NULL",
          "规则引擎无原始输出，raw_output 为 NULL")
    check(sql_scalar(f"SELECT duration_ms IS NOT NULL FROM agent_audit_log WHERE product_id={clean_id};") == "1",
          "duration_ms 有值")
    check(sql_scalar(f"SELECT risk_level FROM agent_audit_log WHERE product_id={clean_id};") == "LOW",
          "risk_level=LOW（干净内容 0~29 分）")
    reasons_raw = sql_scalar(f"SELECT reasons FROM agent_audit_log WHERE product_id={clean_id};")
    try:
        reasons = json.loads(reasons_raw)
        check(isinstance(reasons, list) and len(reasons) >= 1,
              "reasons 为 JSON 数组字符串且至少一条中文原因", detail=str(reasons_raw))
    except (TypeError, json.JSONDecodeError):
        check(False, "reasons 为 JSON 数组字符串且至少一条中文原因", detail=str(reasons_raw))

    # 与 product_audit 一一对应
    check(sql_int(f"SELECT COUNT(*) FROM agent_audit_log WHERE product_id={clean_id};") ==
          sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={clean_id};"),
          "agent_audit_log 与 product_audit 行数一一对应（一次审核一行）")

    # product_title 快照
    check(sql_scalar(f"SELECT product_title FROM agent_audit_log WHERE product_id={clean_id};") ==
          f"{tag} 干净的机械键盘",
          "product_title 为发布时的名称快照（回库核对中文真值）")

    # ---------------- ② 违禁词 → REJECT：风险分下限 80、等级 HIGH ----------------
    print("\n---- ② 违禁词 → REJECT：agent_audit_log 记录风险分与等级 ----")
    bad_payload = dict(clean_payload, title=f"{tag} 代写论文服务")
    _, body = call("POST", "/products", bad_payload, token=owner_token, expect_http=200)
    bad_vo = (body or {}).get("data") or {}
    bad_id = bad_vo.get("id")
    product_ids.append(bad_id)
    check(bad_vo.get("status") == "REJECTED", "命中违禁词被拒", detail=str(bad_vo.get("status")))
    check(sql_scalar(f"SELECT result FROM agent_audit_log WHERE product_id={bad_id};") == "REJECT",
          "agent 日志 result=REJECT")
    bad_score = sql_int(f"SELECT risk_score FROM agent_audit_log WHERE product_id={bad_id};")
    check(bad_score is not None and 80 <= bad_score <= 100,
          "阻断类命中风险分 ≥80（CHECK 约束内）", detail=str(bad_score))
    check(sql_scalar(f"SELECT risk_level FROM agent_audit_log WHERE product_id={bad_id};") == "HIGH",
          "risk_level=HIGH")
    check(("PROHIBITED_CONTENT" in (sql_scalar(
        f"SELECT risk_types FROM agent_audit_log WHERE product_id={bad_id};") or "")),
          "risk_types 含 PROHIBITED_CONTENT 标签")

    # ---------------- ③ 空描述+无图 → MANUAL_REVIEW：中等风险落库 ----------------
    print("\n---- ③ 中等风险 → MANUAL_REVIEW：agent_audit_log 与结论一致 ----")
    manual_payload = dict(clean_payload, title=f"{tag} 待人工确认的商品", description="")
    _, body = call("POST", "/products", manual_payload, token=owner_token, expect_http=200)
    manual_vo = (body or {}).get("data") or {}
    manual_id = manual_vo.get("id")
    product_ids.append(manual_id)
    check(manual_vo.get("status") == "MANUAL_REVIEW", "中等风险转人工复核", detail=str(manual_vo.get("status")))
    check(sql_scalar(f"SELECT result FROM agent_audit_log WHERE product_id={manual_id};") == "MANUAL_REVIEW",
          "agent 日志 result=MANUAL_REVIEW")
    manual_score = sql_int(f"SELECT risk_score FROM agent_audit_log WHERE product_id={manual_id};")
    check(manual_score is not None and 30 <= manual_score <= 69,
          "中等风险分落在 30~69（回库核对真值）", detail=str(manual_score))
    manual_types = sql_scalar(f"SELECT risk_types FROM agent_audit_log WHERE product_id={manual_id};") or ""
    check("INCOMPLETE_INFO" in manual_types and "NO_IMAGE" in manual_types,
          "risk_types 含 INCOMPLETE_INFO 与 NO_IMAGE", detail=manual_types)

    # ---------------- ④ 编辑重审：agent_audit_log 累积（一次审核一行） ----------------
    print("\n---- ④ 编辑重审：agent_audit_log 累积多行 ----")
    # 描述必须保留标题关键词（"干净的机械键盘"），否则规则引擎判 TITLE_DESC_MISMATCH，
    # 叠加无图 NO_IMAGE（50 分）会转 MANUAL_REVIEW——P7 规则语义如此，非缺陷。
    edit_payload = dict(clean_payload, description="P8 冒烟测试商品：干净的机械键盘，编辑后的描述，九五新，已清洁消毒")
    _, body = call("PUT", f"/products/{clean_id}", edit_payload, token=owner_token, expect_http=200)
    check(((body or {}).get("data") or {}).get("status") == "ON_SALE", "编辑重审回到在售")
    check(sql_int(f"SELECT COUNT(*) FROM agent_audit_log WHERE product_id={clean_id};") == 2,
          "发布 + 编辑重审累积 2 行 agent_audit_log")
    check(sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={clean_id};") == 2,
          "product_audit 同步累积 2 行（两表一一对应）")

    # ---------------- ⑤ 审核记录接口版本号回填不受影响 ----------------
    print("\n---- ⑤ GET /products/{id}/audits：版本号回填 ----")
    _, body = call("GET", f"/products/{clean_id}/audits", token=owner_token, expect_http=200)
    records = ((body or {}).get("data") or [])
    check(len(records) == 2, "所有者可查 2 条审核记录")
    check(all(r.get("agentVersion") == "rule-engine-v1" for r in records),
          "记录回填的 agentVersion=rule-engine-v1")
    call("GET", f"/products/{clean_id}/audits", token=other_token, expect_http=403)
    call("GET", f"/products/{clean_id}/audits", token=None, expect_http=401)

    # ---------------- ⑥ 他人视角不可见性回归（P7 语义保持） ----------------
    print("\n---- ⑥ 可见性回归：AI 日志不改变商品可见性 ----")
    call("GET", f"/products/{clean_id}", token=other_token, expect_http=200)
    call("GET", f"/products/{bad_id}", token=other_token, expect_http=403)
    call("GET", f"/products/{manual_id}", token=other_token, expect_http=403)

    # ---------------- 清理 ----------------
    print("\n---- 清理 ----")
    id_list = ",".join(str(i) for i in product_ids if i)
    if id_list:
        sql(f"DELETE FROM product WHERE id IN ({id_list});")
    # 兜底：清掉历史失败运行残留的 p8smoke 商品（避免 FK 卡住用户删除）
    sql("DELETE FROM product WHERE title LIKE 'P8SMK%';")
    sql("DELETE FROM user_credit WHERE user_id IN (SELECT id FROM user WHERE username LIKE 'p8smoke%');")
    sql("DELETE FROM user WHERE username LIKE 'p8smoke%';")
    left_audits = sql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_title LIKE '{tag}%';") or 0
    left_logs = sql_int(f"SELECT COUNT(*) FROM agent_audit_log WHERE product_id NOT IN (SELECT id FROM product);") or 0
    check(left_audits == 0, "product / product_audit 清理干净（级联）", detail=str(left_audits))
    check(left_logs == 0, "agent_audit_log 无孤儿行（级联清理）", detail=str(left_logs))

    print(f"\n===== P8 冒烟结果：{passed} 通过 / {failed} 失败 =====")
    sys.exit(0 if failed == 0 else 1)


if __name__ == "__main__":
    main()
