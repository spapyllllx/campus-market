#!/usr/bin/env bash
# 求购 / 需求广场 —— 浏览器 UI 验收（scripts/e2e_want/run.sh）。
#
# 为什么要这一层：want_smoke.py 走 HTTP，能证明接口契约对；但本轮前端改动很大
# （出售/求购双 tab、发布页类型切换、求购文案全套、卡片占位图与角标），
# 接口对不代表页面画得对 —— 这里用真实浏览器把渲染结果与关键文案钉住。
#
# 前置：
#   1) 后端 8081、前端 5173 均在运行（前端必须 5173：后端 CORS 只放行该源）；
#   2) 已 source scripts/dev-env.sh（脚本内会自动 source）。
#
# 运行：bash scripts/e2e_want/run.sh
# 产物：同目录 01~05 截图 + seed.json（跑完自动清理数据库）。
#
# 本机坑（沿用 e2e_p12~p16 实测）：
#   - agent-browser daemon 跨 Bash 调用会断连 → 全流程必须在这一个 shell 里跑完；
#   - node 版本目录会随升级变化（当前 22.22.2-6，历史上是 -3）→ 动态探测，不写死；
#   - eval 返回值可能被多包一层引号 → 断言用 contains，精确比对先 tr -d '"'；
#   - 等待一律轮询，不用固定 sleep（Vite 首次编译某个路由 chunk 明显更慢）。

set -u

SELF="${BASH_SOURCE[0]}"
SHOT_LINUX="$(cd "${SELF%/*}" && pwd)"
ROOT_LINUX="$(cd "$SHOT_LINUX/../.." && pwd)"
SHOT="$(cygpath -m "$SHOT_LINUX" 2>/dev/null || echo "$SHOT_LINUX")"

if [ -z "${DB_PASSWORD:-}" ] && [ -f "$ROOT_LINUX/scripts/dev-env.sh" ]; then
  . "$ROOT_LINUX/scripts/dev-env.sh" >/dev/null 2>&1
fi

# --- 动态定位 node 与 agent-browser（写死版本号会在升级后直接失败）---
NODE_DIR="$(ls -d /c/Users/spapy/.workbuddy/binaries/node/versions/22.* 2>/dev/null | sort -V | tail -1)"
AB_JS="${AB_JS:-C:/Users/spapy/.workbuddy/binaries/node/agent-browser-global/node_modules/agent-browser/bin/agent-browser.js}"
PY="${PY:-python}"
[ -n "$NODE_DIR" ] && export PATH="$NODE_DIR:$PATH"
unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy

BASE="${E2E_BASE:-http://localhost:5173}"
export E2E_BASE="$BASE"

ab() { node "$AB_JS" "$@" 2>/dev/null || true; }

PASS=0; FAIL=0
check() { if [ "$1" = "$2" ]; then PASS=$((PASS+1)); echo "  [PASS] $3 = $1"; else FAIL=$((FAIL+1)); echo "  [FAIL] $3 期望『$2』实际『$1』"; fi; }
contains() { case "$1" in *"$2"*) PASS=$((PASS+1)); echo "  [PASS] $3 含『$2』";; *) FAIL=$((FAIL+1)); echo "  [FAIL] $3 期望含『$2』，实际『$1』";; esac; }
not_contains() { case "$1" in *"$2"*) FAIL=$((FAIL+1)); echo "  [FAIL] $3 不该含『$2』，实际『$1』";; *) PASS=$((PASS+1)); echo "  [PASS] $3 不含『$2』";; esac; }

rm -f "$SHOT"/*.png 2>/dev/null
cd "$ROOT_LINUX" || exit 2

# ---------------------------------------------------------------- 播种（HTTP）
SEED="$SHOT/seed.json"
echo "== 播种：注册需求方 + 发布两条求购帖（一条无图 / 一条带图）=="
"$PY" - "$SEED" <<'PYEOF' || exit 3
import io, json, sys, time
sys.path.insert(0, "scripts")
import want_smoke as W

stamp = str(int(time.time()))[-6:]
user = "wante2e" + stamp
nick = "求购演示需求方"
tag = "WANTE2E" + stamp

st, _ = W.call("POST", "/auth/register", {"username": user, "password": W.PWD, "nickname": nick})
if st != 200:
    print("[致命] 注册失败", st); sys.exit(3)
st, body = W.call("POST", "/auth/login", {"username": user, "password": W.PWD})
tok = (W.d(body) or {}).get("token")
uid = ((W.d(body) or {}).get("user") or {}).get("id")

_, tree = W.call("GET", "/categories/tree")
cat = None
for node in W.d(tree):
    for c in (node.get("children") or []):
        cat = c.get("id"); break
    if cat: break

def pub(title, extra=None):
    p = {"type": "WANT", "categoryId": cat, "title": title,
         "description": "想收一台 24 寸二手显示器，预算 300 左右，成色九成新即可",
         "price": 300, "conditionLevel": "LIKE_NEW",
         "tradeMethod": "FACE_TO_FACE", "tradeLocation": "图书馆门口"}
    p.update(extra or {})
    st, body = W.call("POST", "/products", p, token=tok)
    if st != 200:
        print("[致命] 发布求购失败", st, body); sys.exit(3)
    return W.d(body)

p1 = pub(f"{tag} 求购二手显示器")                       # 无图 → 列表占位图兜底
img = W.upload_png(tok)
p2 = pub(f"{tag} 求购机械键盘", {"coverImage": img, "images": [img]})

# 旁观者（供货方视角）：详情页的「我要供货 / 联系需求方」只有**非发布者**才看得到，
# 发布者本人看到的是「编辑需求 / 我的需求」——两种视角都必须验，否则断言会假红。
viewer = "wantview" + stamp
W.call("POST", "/auth/register", {"username": viewer, "password": W.PWD, "nickname": "求购演示供货方"})
stv, bodyv = W.call("POST", "/auth/login", {"username": viewer, "password": W.PWD})
vtok = (W.d(bodyv) or {}).get("token")
vid = ((W.d(bodyv) or {}).get("user") or {}).get("id")
if not vtok:
    print("[致命] 旁观者登录失败"); sys.exit(3)

json.dump({"tag": tag, "user": user, "nick": nick, "token": tok, "uid": uid,
           "viewer": viewer, "viewerToken": vtok, "viewerId": vid,
           "noImageId": p1["id"], "withImageId": p2["id"], "img": img},
          io.open(sys.argv[1], "w", encoding="utf-8"), ensure_ascii=False)
print(f"  [OK] 无图求购 id={p1['id']} 状态={p1['status']}；带图求购 id={p2['id']} 状态={p2['status']}")
PYEOF

read -r TOKEN TAG USERID NOIMG VTOKEN < <("$PY" -c "
import json;d=json.load(open(r'$SEED',encoding='utf-8'))
print(d['token'], d['tag'], d['uid'], d['noImageId'], d['viewerToken'])" | tr -d '\r')
if [ -z "${TOKEN:-}" ]; then echo "[致命] 读不到 seed.json"; exit 2; fi
echo "关键字=$TAG 无图帖=$NOIMG | 基址=$BASE"

# 注入令牌（store 初始化时直接读 localStorage，reload 后由 /auth/me 换回用户资料）
path_qs()   { ab eval "(function(){return '|path='+location.pathname+'|qs='+location.search+'|';})()"; }
body_text() { ab eval "(function(){var e=document.querySelector('.app-body')||document.body;return '|page='+e.textContent.replace(/\\s+/g,' ')+'|';})()"; }
want_tab()  { ab eval "(function(){var b=document.querySelector('.type-tab.is-active')||document.querySelector('.type-tab.active');return '|tab='+(b?b.textContent.replace(/\\s+/g,'').trim():'(none)')+'|';})()"; }

field() { case "$1" in *"|$2="*) echo "${1#*"|$2="}" | sed 's/|.*//' ;; *) echo "" ;; esac; }

wait_text() {  # wait_text <needle> <rounds>
  local i=0
  while [ $i -lt ${2:-20} ]; do
    local t; t="$(body_text)"
    case "$t" in *"$1"*) echo "$t"; return 0 ;; esac
    i=$((i+1)); sleep 1
  done
  echo "$t"
}

ab open "$BASE/login"
ab eval "localStorage.setItem('campus_market_token', '$TOKEN'); 'ok'"

# ---------------------------------------------------------------- 01 求购 tab
echo
echo "===== 01 求购广场（/market?type=WANT）====="
ab open "$BASE/market?type=WANT"
T="$(wait_text "$TAG" 25)"
contains "$T" "$TAG 求购二手显示器" "求购列表出现无图求购帖"
contains "$T" "$TAG 求购机械键盘"   "求购列表出现带图求购帖"
contains "$T" "求购需求 · 暂无图片"  "无图求购卡片的占位文案"
contains "$T" "期望价"              "卡片价格语义为期望价"
contains "$T" "我要求购"            "页面提供求购 tab"
not_contains "$T" "售价 ¥"          "求购 tab 不出现『售价 ¥』口径"
contains "$(want_tab)" "求购"       "『求购』tab 处于激活态"
ab screenshot "$SHOT/01-want-market.png" >/dev/null
echo "  截图 01-want-market.png"

# ---------------------------------------------------------------- 02 出售 tab
echo
echo "===== 02 出售广场（/market 缺省）====="
ab open "$BASE/market"
S="$(wait_text "商品广场" 20)"
not_contains "$S" "$TAG" "出售 tab 不混入求购帖"
ab screenshot "$SHOT/02-sale-market.png" >/dev/null
echo "  截图 02-sale-market.png"

# ---------------------------------------------------------------- 03 发布页
echo
echo "===== 03 发布页求购模式（/publish?type=WANT）====="
ab open "$BASE/publish?type=WANT"
P="$(wait_text "我要求购" 25)"
contains "$P" "我要求购"   "发布页有『我要求购』选项"
contains "$P" "需求说明"   "求购模式下描述区文案为『需求说明』"
contains "$P" "期望价"     "求购模式下价格区文案为『期望价』"
contains "$P" "求购物品"   "求购模式下标题占位为『求购物品』"
contains "$P" "成色要求"   "求购模式下成色文案为『成色要求』"
ab screenshot "$SHOT/03-publish-want.png" >/dev/null
echo "  截图 03-publish-want.png"

# ---------------------------------------------------------------- 04 求购详情
echo
echo "===== 04 求购帖详情 —— 发布者视角 ====="
ab open "$BASE/products/$NOIMG"
D="$(wait_text "求购需求" 25)"
contains "$D" "求购需求"  "详情页有『求购需求』标签"
contains "$D" "期望价"    "详情页价格语义为期望价"
contains "$D" "需求方"    "详情页发布者角色为需求方"
contains "$D" "需求说明"  "详情页描述区标题为『需求说明』"
contains "$D" "编辑需求"  "本人视角按钮为『编辑需求』"
not_contains "$D" "我要供货" "本人视角不出现『我要供货』"
ab screenshot "$SHOT/04-want-detail-owner.png" >/dev/null
echo "  截图 04-want-detail-owner.png"

echo
echo "===== 04b 求购帖详情 —— 供货方视角 ====="
ab eval "localStorage.setItem('campus_market_token', '$VTOKEN'); 'ok'" >/dev/null
ab open "$BASE/products/$NOIMG"
V="$(wait_text "我要供货" 25)"
contains "$V" "我要供货"    "供货方视角主按钮为『我要供货』"
contains "$V" "联系需求方"  "供货方视角沟通按钮为『联系需求方』"
contains "$V" "收藏需求"    "供货方视角收藏按钮为『收藏需求』"
not_contains "$V" "编辑需求" "供货方视角不出现『编辑需求』"
ab screenshot "$SHOT/04b-want-detail-supplier.png" >/dev/null
echo "  截图 04b-want-detail-supplier.png"

# 切回发布者身份，供 05「我的发布」用
ab eval "localStorage.setItem('campus_market_token', '$TOKEN'); 'ok'" >/dev/null

# ---------------------------------------------------------------- 05 我的发布
echo
echo "===== 05 我的发布（/products/my）====="
ab open "$BASE/products/my"
M="$(wait_text "我的发布" 25)"
contains "$M" "我的发布" "页面标题为『我的发布』"
contains "$M" "求购"     "列表有类型列且标出求购"
ab screenshot "$SHOT/05-my-products.png" >/dev/null
echo "  截图 05-my-products.png"

# ---------------------------------------------------------------- 清理
echo
echo "===== 清理 e2e 数据 ====="
"$PY" - <<'PYEOF'
import os, subprocess
def mysql(sql):
    r = subprocess.run(["docker","exec","campus-market-mysql","mysql","-ucampus_app",
                    "-p"+os.environ.get("DB_PASSWORD",""),"--default-character-set=utf8mb4",
                    "campus_market","-N","-e",sql], capture_output=True)
    return (r.stdout or b"").decode("utf-8", errors="replace")

# 按用户名模式清理（而非只删本轮 uid）：上一轮中途失败留下的账号与商品也一并扫掉，
# 保证脚本可重复执行、每轮结束都回到基线。
ids = ("(SELECT id FROM user WHERE username LIKE 'wante2e%' OR username LIKE 'wantview%')")
steps = [
    "DELETE FROM review WHERE reviewer_id IN %s OR reviewee_id IN %s;" % (ids, ids),
    "DELETE FROM trade WHERE buyer_id IN %s OR seller_id IN %s;" % (ids, ids),
    "DELETE FROM message WHERE conversation_id IN (SELECT id FROM conversation WHERE buyer_id IN %s OR seller_id IN %s);" % (ids, ids),
    "DELETE FROM conversation WHERE buyer_id IN %s OR seller_id IN %s;" % (ids, ids),
    "DELETE FROM favorite WHERE user_id IN %s;" % ids,
    "DELETE FROM product_image WHERE product_id IN (SELECT id FROM product WHERE user_id IN %s);" % ids,
    "DELETE FROM product_audit WHERE product_id IN (SELECT id FROM product WHERE user_id IN %s);" % ids,
    "DELETE FROM agent_audit_log WHERE product_id IN (SELECT id FROM product WHERE user_id IN %s);" % ids,
    "DELETE FROM product WHERE user_id IN %s;" % ids,
    "DELETE FROM user_credit WHERE user_id IN %s;" % ids,
    # 不能写 DELETE ... WHERE id IN (SELECT id FROM user ...)：MySQL 1093 禁止同表子查询，
    # 这条**静默失败**过一次（账号残留），改成直接按用户名模式删。
    "DELETE FROM user WHERE username LIKE 'wante2e%' OR username LIKE 'wantview%';",
]
for s in steps:
    mysql(s)
left = mysql("SELECT COUNT(*) FROM user WHERE username LIKE 'wante2e%' OR username LIKE 'wantview%';")
print("  [OK] 清理后残留账号数 =", left.strip() or "?")
PYEOF

ab close --all >/dev/null
echo
echo "===== 求购 UI 验收：$PASS 通过 / $FAIL 失败 ====="
[ "$FAIL" -eq 0 ] || exit 1
