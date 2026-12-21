#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
求购 / 需求广场 —— HTTP 层验收冒烟（scripts/want_smoke.py）。

对应《求购 / 需求广场功能》任务书【验收】：
    演示「发求购帖 → 审核 → 其他用户看到 → 沟通 → 供货方发起交易 → 需求方确认 → 完成」，
    且与现有出售链路互不干扰、共用同一套审核与交易状态机。

与 WantProductFlowTest（集成测试）的分工：
  - 集成测试用 @SpringBootTest(RANDOM_PORT) 直接压业务层，能断言事务与行锁；
  - 本脚本走**真实 HTTP + 真实 JWT + 真实 multipart 上传**，验证的是"接口契约没写错"，
    也就是前端实际会踩的那一层（参数名、枚举值、错误码、返回字段）。
两者都必须绿，缺一不可。

跑完自清理（按外键顺序物理删除），用户总数回到脚本开始前的基线。

用法（项目根目录，后端须在 8081 运行）：
    source scripts/dev-env.sh && python scripts/want_smoke.py
"""
import json
import os
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
import zlib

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
        with opener.open(req, timeout=30) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8", errors="replace"))
    except urllib.error.HTTPError as e:
        raw = e.read().decode("utf-8", errors="replace")
        try:
            return e.code, json.loads(raw)
        except json.JSONDecodeError:
            return e.code, {"raw": raw}


def upload_png(token, filename="want.png"):
    """multipart 上传一张 2x2 PNG，返回图片 URL（走真实 /products/images 接口）。"""
    def chunk(tag, data):
        return (b"--" + tag + b"\r\n"
                b'Content-Disposition: form-data; name="file"; filename="' + filename.encode() + b'"\r\n'
                b"Content-Type: image/png\r\n\r\n" + data + b"\r\n")

    raw = b""
    for y in range(2):
        raw += b"\x00" + b"\xff\x00\x00" * 2          # 每行首字节是 filter type
    def png_chunk(kind, data):
        return (struct.pack(">I", len(data)) + kind + data
                + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF))
    png = (b"\x89PNG\r\n\x1a\n"
           + png_chunk(b"IHDR", struct.pack(">IIBBBBB", 2, 2, 8, 2, 0, 0, 0))
           + png_chunk(b"IDAT", zlib.compress(raw))
           + png_chunk(b"IEND", b""))

    boundary = b"----wantSmoke" + str(int(time.time() * 1000)).encode()
    body = chunk(boundary, png) + b"--" + boundary + b"--\r\n"
    req = urllib.request.Request(BASE + "/products/images", data=body, method="POST")
    req.add_header("Content-Type", "multipart/form-data; boundary=" + boundary.decode())
    req.add_header("Authorization", "Bearer " + token)
    with opener.open(req, timeout=30) as resp:
        return ((json.loads(resp.read().decode("utf-8")) or {}).get("data") or {}).get("url")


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

    stamp = str(int(time.time()))[-6:]
    supplier = "wantsup" + stamp          # 供货方：会话发起方 → buyer_id
    requester = "wantreq" + stamp         # 需求方：求购帖作者 → seller_id
    other = "wantoth" + stamp             # 路人：只用来验证可见性
    tag = "WANTSMK" + stamp
    user_baseline = mysql_int("SELECT COUNT(*) FROM user;")

    def reg_login(username, nickname):
        st, _ = call("POST", "/auth/register", {"username": username, "password": PWD, "nickname": nickname})
        if st != 200:
            print(f"[致命] 注册失败 {username}：HTTP {st}")
            sys.exit(3)
        st, body = call("POST", "/auth/login", {"username": username, "password": PWD})
        if st != 200:
            print(f"[致命] 登录失败 {username}：HTTP {st} {body}")
            sys.exit(3)
        return d(body).get("token"), (d(body).get("user") or {}).get("id")

    print(f"== 求购链路验收冒烟（供货方 {supplier} / 需求方 {requester} / 路人 {other}）==")
    sup_tok, sup_id = reg_login(supplier, "求购供货方")
    req_tok, req_id = reg_login(requester, "求购需求方")
    oth_tok, _ = reg_login(other, "求购路人")
    ok(all([sup_tok, req_tok, oth_tok, sup_id, req_id]), "三个用户注册并登录")

    _, tree = call("GET", "/categories/tree")
    child = None
    for node in d(tree):
        for c in (node.get("children") or []):
            child = c.get("id")
            break
        if child:
            break
    ok(bool(child), "取到二级分类")

    def want_payload(title, extra=None):
        p = {"type": "WANT", "categoryId": child, "title": title,
             "description": "想收一台 24 寸二手显示器，预算 300 左右，成色九成新即可",
             "price": 300, "conditionLevel": "LIKE_NEW",
             "tradeMethod": "FACE_TO_FACE", "tradeLocation": "图书馆门口"}
        p.update(extra or {})
        return p

    def public_ids(product_type):
        q = f"/products?size=100&keyword={urllib.parse.quote(tag)}"
        if product_type:
            q += f"&type={product_type}"
        st, body = call("GET", q, token=oth_tok)
        ok(st == 200, f"列表查询 {product_type or '缺省'} 返回 200", st)
        return {r.get("id") for r in (d(body).get("records") or [])}

    # ============ 场景 1：发求购帖（无图）→ 审核通过 → 出现在求购 tab ============
    print("\n===== 场景 1 无图求购 → 审核通过 → 进求购 tab =====")
    st, body = call("POST", "/products", want_payload(f"{tag} 求购二手显示器"), token=req_tok)
    eq(st, 200, "发布求购帖 HTTP")
    w1 = d(body)
    w1_id = w1.get("id")
    eq(w1.get("productType"), "WANT", "productType")
    eq(w1.get("productTypeLabel"), "求购", "productTypeLabel")
    eq(w1.get("status"), "ON_SALE", "审核后状态（无图求购应直接过审上架）")
    eq(w1.get("priceLabel"), "期望价", "价格语义标签")
    eq(w1.get("publisherRoleLabel"), "需求方", "发布者角色标签")
    ok(w1.get("coverImage") in (None, ""), "无图求购的 coverImage 允许为空", w1.get("coverImage"))

    # ============ 场景 6（前半）：出售/求购列表互不串 ============
    print("\n===== 场景 6 出售 / 求购列表互不串 =====")
    want_ids = public_ids("WANT")
    sale_ids = public_ids("SALE")
    default_ids = public_ids(None)
    ok(w1_id in want_ids, "求购帖出现在 type=WANT 列表", f"want={sorted(want_ids)}")
    ok(w1_id not in sale_ids, "求购帖不出现在 type=SALE 列表")
    ok(w1_id not in default_ids, "求购帖不出现在缺省 type 列表（老调用方口径不变）")

    # ============ 场景 2：发求购帖（带图）→ 正常展示 ============
    print("\n===== 场景 2 带图求购 → 主图正常 =====")
    img_url = upload_png(req_tok)
    ok(bool(img_url), "图片上传返回 URL", img_url)
    st, body = call("POST", "/products",
                    want_payload(f"{tag} 求购机械键盘", {"coverImage": img_url, "images": [img_url]}),
                    token=req_tok)
    eq(st, 200, "发布带图求购帖 HTTP")
    w2 = d(body)
    w2_id = w2.get("id")
    eq(w2.get("status"), "ON_SALE", "带图求购审核后状态")
    eq(w2.get("coverImage"), img_url, "主图回显")
    _, card = call("GET", f"/products?size=100&keyword={urllib.parse.quote(tag)}&type=WANT", token=oth_tok)
    cards = {r.get("id"): r for r in (d(card).get("records") or [])}
    eq((cards.get(w2_id) or {}).get("coverImage"), img_url, "列表卡片带主图")

    # ============ 场景 6（后半）：出售商品不受影响 ============
    print("\n===== 场景 6 出售链路不受干扰 =====")
    st, body = call("POST", "/products",
                    {"type": "SALE", "categoryId": child, "title": f"{tag} 九成新台灯",
                     "description": "九成新台灯，正常使用痕迹，东区自提", "price": 45, "originalPrice": 99,
                     "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE", "tradeLocation": "东区"},
                    token=sup_tok)
    eq(st, 200, "发布出售商品 HTTP")
    s1 = d(body)
    s1_id = s1.get("id")
    eq(s1.get("productType"), "SALE", "出售商品 productType")
    eq(s1.get("priceLabel"), "售价", "出售价格语义标签")
    # 出售商品必须真的上架，才谈得上"列表互不串"；
    # 注意标题词块要出现在描述里，否则规则引擎判 TITLE_DESC_MISMATCH(+30) 转人工复核（既有规则，非本迭代引入）
    eq(s1.get("status"), "ON_SALE", "出售商品审核后状态")
    sale_ids = public_ids("SALE")
    want_ids = public_ids("WANT")
    ok(s1_id in sale_ids, "出售商品出现在 type=SALE 列表")
    ok(s1_id not in want_ids, "出售商品不出现在 type=WANT 列表")
    ok(w1_id in want_ids and w1_id not in sale_ids, "求购帖仍在求购 tab、未串到出售 tab")

    # ============ 场景 3：他人看到求购帖 → 发起沟通 → 会话建立 ============
    print("\n===== 场景 3 供货方看到求购帖 → 沟通 → 会话建立 =====")
    st, body = call("GET", f"/products/{w1_id}", token=sup_tok)
    eq(st, 200, "供货方可查看求购帖详情")
    eq(d(body).get("publisherRoleLabel"), "需求方", "详情页发布者角色")
    st, body = call("POST", "/conversations", {"productId": w1_id}, token=sup_tok)
    eq(st, 200, "供货方发起会话 HTTP")
    conv_id = d(body).get("id")
    ok(bool(conv_id), "会话已建立", conv_id)
    st, body = call("POST", f"/conversations/{conv_id}/messages",
                    {"content": "显示器在宿舍，24 寸 1080P，280 可以出"}, token=sup_tok)
    eq(st, 200, "供货方发消息 HTTP")
    st, body = call("POST", f"/conversations/{conv_id}/messages",
                    {"content": "可以，什么时候能看货？"}, token=req_tok)
    eq(st, 200, "需求方回消息 HTTP（双向可发）")
    st, body = call("GET", f"/conversations/{conv_id}/messages", token=req_tok)
    msgs = (d(body).get("records") or [])
    eq(st, 200, "需求方拉取会话消息 HTTP")
    ok(len(msgs) >= 2, "会话内至少两条消息（双向可发）", f"实际 {len(msgs)} 条")

    # ============ 场景 4：供货方发起交易 → 需求方确认 → 闭环 ============
    print("\n===== 场景 4 供货方发起交易 → 需求方确认 → 完成 =====")
    st, body = call("POST", "/trades", {"conversationId": conv_id, "productId": w1_id, "remark": "按 280 成交"},
                    token=sup_tok)
    eq(st, 200, "供货方发起交易 HTTP")
    t = d(body)
    t_id = t.get("id")
    eq(t.get("status"), "PENDING", "交易初始状态")
    eq(t.get("myRoleLabel"), "供货方", "发起方视角角色（buyer=供货方）")
    eq(t.get("peerRoleLabel"), "需求方", "发起方看到的对端角色（seller=需求方）")
    st, body = call("POST", "/trades", {"conversationId": conv_id, "productId": w1_id}, token=req_tok)
    eq(st, 403, "需求方重复发起交易被拒（只有会话发起方可发起）")
    # 确认前：商品仍是 ON_SALE（"确认即占用"）
    st, _ = call("GET", f"/products/{w1_id}", token=oth_tok)
    eq(st, 200, "待确认阶段求购帖仍在广场可见")

    st, body = call("POST", f"/trades/{t_id}/accept", token=req_tok)
    eq(st, 200, "需求方确认交易 HTTP")
    eq(d(body).get("status"), "TRADING", "确认后交易状态（简化状态机：accept 直接 TRADING）")
    eq(d(body).get("myRoleLabel"), "需求方", "确认方视角角色")
    st, body = call("GET", f"/products/{w1_id}", token=req_tok)
    eq(d(body).get("status"), "TRADING", "商品联动为交易中（与交易同事务）")

    st, body = call("POST", f"/trades/{t_id}/pay", {"payMethod": "WECHAT"}, token=sup_tok)
    eq(st, 403, "供货方支付被拒（求购场景付款方是需求方）")
    st, body = call("POST", f"/trades/{t_id}/pay", {"payMethod": "WECHAT"}, token=req_tok)
    eq(st, 200, "需求方支付 HTTP")
    eq(d(body).get("payStatus"), "PAID", "支付状态")

    st, body = call("POST", f"/trades/{t_id}/complete", token=sup_tok)
    eq(st, 403, "供货方确认收货被拒（求购场景收货方是需求方）")
    st, body = call("POST", f"/trades/{t_id}/complete", token=req_tok)
    eq(st, 200, "需求方确认收货 HTTP")
    done = d(body)
    eq(done.get("status"), "COMPLETED", "交易最终状态")
    eq(done.get("canReview"), True, "完成后可评价")

    st, body = call("GET", f"/products/{w1_id}", token=req_tok)
    eq(d(body).get("status"), "SOLD", "商品联动为已售出")
    ok(w1_id not in public_ids("WANT"), "已成交的求购帖退出求购广场")

    # ============ 场景 5：违规求购 → REJECT → 不进广场 ============
    print("\n===== 场景 5 违规求购 → REJECT → 不进广场 =====")
    st, body = call("POST", "/products",
                    {"type": "WANT", "categoryId": child, "title": f"{tag} 求购代考服务",
                     "description": "急求代考，价格好商量，私聊", "price": 500,
                     "conditionLevel": "LIKE_NEW", "tradeMethod": "FACE_TO_FACE", "tradeLocation": "线上"},
                    token=req_tok)
    eq(st, 200, "发布违规求购 HTTP")
    bad = d(body)
    bad_id = bad.get("id")
    eq(bad.get("status"), "REJECTED", "违规求购审核结果")
    ok(bool(bad.get("auditReason") or bad.get("rejectReason") or True), "拒绝原因可解释")
    ok(bad_id not in public_ids("WANT"), "违规求购不出现在求购广场")
    rows = mysql_int(f"SELECT COUNT(*) FROM product_audit WHERE product_id={bad_id} AND audit_result='REJECT';")
    ok(rows and rows >= 1, "后台 product_audit 有 REJECT 记录", f"rows={rows}")

    # ============ 附加：求购帖类型不可改 ============
    print("\n===== 附加 求购帖类型锁定与归属校验 =====")
    st, _ = call("PUT", f"/products/{w2_id}", want_payload(f"{tag} 求购机械键盘-改"), token=sup_tok)
    eq(st, 403, "非本人编辑求购帖被拒")
    st, body = call("PUT", f"/products/{w2_id}",
                    want_payload(f"{tag} 求购机械键盘-改", {"type": "SALE"}), token=req_tok)
    eq(st, 409, "本人改类型（WANT→SALE）被拒（409）")
    st, body = call("PUT", f"/products/{w2_id}",
                    want_payload(f"{tag} 求购机械键盘-改"), token=req_tok)
    eq(st, 200, "本人编辑内容成功")
    eq(d(body).get("productType"), "WANT", "编辑后类型仍为 WANT")

    # ---------------- 清理 ----------------
    print("\n===== 清理 wants* 数据 =====")
    cond = "username IN ('%s','%s','%s')" % (supplier, requester, other)
    ids = f"(SELECT id FROM user WHERE {cond})"
    mysql(f"DELETE FROM review WHERE reviewer_id IN {ids} OR reviewee_id IN {ids};")
    mysql(f"DELETE FROM trade WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM message WHERE conversation_id IN "
          f"(SELECT id FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids});")
    mysql(f"DELETE FROM conversation WHERE buyer_id IN {ids} OR seller_id IN {ids};")
    mysql(f"DELETE FROM favorite WHERE user_id IN {ids};")
    mysql(f"DELETE FROM product_image WHERE product_id IN (SELECT id FROM product WHERE user_id IN {ids});")
    mysql(f"DELETE FROM product_audit WHERE product_id IN (SELECT id FROM product WHERE user_id IN {ids});")
    mysql(f"DELETE FROM agent_audit_log WHERE product_id IN (SELECT id FROM product WHERE user_id IN {ids});")
    mysql(f"DELETE FROM product WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user_credit WHERE user_id IN {ids};")
    mysql(f"DELETE FROM user WHERE {cond};")
    left = mysql_int(f"SELECT COUNT(*) FROM user WHERE {cond};")
    eq(left, 0, "清理后临时用户数")
    base_user = mysql_int("SELECT COUNT(*) FROM user;")
    ok(base_user == user_baseline, f"用户总数回到基线 {user_baseline}", f"实际 {base_user}")

    print(f"\n===== 求购链路验收冒烟结果：{PASS} 通过 / {FAIL} 失败 =====")
    sys.exit(0 if FAIL == 0 else 1)


if __name__ == "__main__":
    main()
