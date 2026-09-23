#!/usr/bin/env bash
# P14 用户信誉分 —— 浏览器 E2E 驱动脚本（scripts/e2e_p14/run_e2e.sh）。
#
# 前置：
#   1) 后端在 8081 运行（含 P14 代码）：cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run
#   2) 前端在 5173 运行（必须 5173，CORS 只放行 localhost:5173）
#   3) 已播种数据：python scripts/e2e_p14/seed.py
#
# 运行：bash scripts/e2e_p14/run_e2e.sh
# 产物：同目录 01~NN 截图；跑完 python scripts/e2e_p14/cleanup.py 清理。
#
# 覆盖：
#   1) 未登录直达 /profile 被守卫带 redirect
#   2) 卖家登录 → 个人中心「我的信誉」= 98（seed 预置的 1★）
#   3) 买家登录 → 「我的信誉」= 100、收到评价 0、平均分暂无（评价别人不影响自己）
#   4) 买家在「我的交易」给 T1 打 1★ → 提交（UI 正向链路）
#   5) 重新登录卖家 → 信誉分 98 → 96、收到评价 2、差评 2（评价驱动重算，核心闭环）
#   6) 零交易账号 → 100 分、收到评价 0、完成交易 0
#   7) 非回归：导航旧项仍在
#
# 本机约定同 e2e_p12 / e2e_p13（cygpath 转 Windows 路径、eval+原生 click、同 shell 跑完、
# wait_fn 轮询替代 sleep、tr -d '\r'、登录用 localStorage 令牌自证）。
#
# 注意：bash 双引号包裹的 python -c / node -e 里**不得出现裸双引号**（会提前终结字符串），
#       注释与字符串统一用中文引号或不用引号。

set -u

_PORTABLE_GIT="/c/Users/spapy/.workbuddy/binaries/PortableGit/versions/1.2.0/usr/bin"
[ -d "$_PORTABLE_GIT" ] && case ":$PATH:" in *":$_PORTABLE_GIT:"*) ;; *) export PATH="$_PORTABLE_GIT:$PATH" ;; esac

SELF="${BASH_SOURCE[0]}"
SHOT_LINUX="$(cd "${SELF%/*}" && pwd)"
ROOT_LINUX="$(cd "$SHOT_LINUX/../.." && pwd)"
SHOT="$(cygpath -m "$SHOT_LINUX" 2>/dev/null || echo "$SHOT_LINUX")"
SEED="$SHOT/seed.json"

if [ -z "${DB_PASSWORD:-}" ] && [ -f "$ROOT_LINUX/scripts/dev-env.sh" ]; then
  . "$ROOT_LINUX/scripts/dev-env.sh" >/dev/null 2>&1
fi

BASE="${E2E_BASE:-http://localhost:5173}"
NODE_BIN="${NODE_BIN:-C:/Users/spapy/.workbuddy/binaries/node/versions/22.22.2-3}"
AB_JS="${AB_JS:-C:/Users/spapy/.workbuddy/binaries/node/agent-browser-global/node_modules/agent-browser/bin/agent-browser.js}"
PY="${PY:-C:/Users/spapy/.workbuddy/binaries/python/versions/3.13.12/python.exe}"

export PATH="$NODE_BIN:$PATH"
unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy

ab() { node "$AB_JS" "$@" || true; }

PASS=0; FAIL=0
check() { if [ "$1" = "$2" ]; then PASS=$((PASS+1)); echo "  [PASS] $3 = $1"; else FAIL=$((FAIL+1)); echo "  [FAIL] $3 期望『$2』实际『$1』"; fi; }
contains() { case "$1" in *"$2"*) PASS=$((PASS+1)); echo "  [PASS] $3 含『$2』（实际 $1）";; *) FAIL=$((FAIL+1)); echo "  [FAIL] $3 期望含『$2』实际 $1";; esac; }

if [ ! -f "$SEED" ]; then
  echo "缺少 $SEED —— 先运行 python scripts/e2e_p14/seed.py"; exit 2
fi

read -r BUYER SELLER FRESH T1NO SSB SSA SRB SRA SBB SBA BS BR FS FR CT FC \
  < <("$PY" -c "
import json
d=json.load(open(r'$SEED',encoding='utf-8'));e=d['expect']
print(d['buyer']['username'], d['seller']['username'], d['fresh']['username'], e['t1No'],
      e['sellerScoreBefore'], e['sellerScoreAfter'], e['sellerReceivedBefore'], e['sellerReceivedAfter'],
      e['sellerBadBefore'], e['sellerBadAfter'], e['buyerScore'], e['buyerReceived'],
      e['freshScore'], e['freshReceived'], e['completedTrades'], e['freshCompleted'])
" | tr -d '\r')

if [ -z "${BUYER:-}" ]; then echo "[致命] 读不到 seed.json 的期望值：$SEED"; exit 2; fi
PWD_="Test@123456"
echo "买家=$BUYER 卖家=$SELLER 零交易=$FRESH 基址=$BASE 截图目录=$SHOT"
echo "期望：卖家 $SSB → $SSA 分（收到评价 $SRB → $SRA、差评 $SBB → $SBA）；买家恒 $BS 分；零交易 $FS 分"

# ---------------------------------------------------------------- eval 取值助手
credit_text() { ab eval "(function(){var e=document.querySelector('.credit-detail');return '|credit='+(e?e.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }
score_text()  { ab eval "(function(){var e=document.querySelector('.credit-score-big');return '|score='+(e?e.textContent.trim():'(none)')+'|';})()"; }
nav_text()    { ab eval "(function(){var s=[],seen={};[].forEach.call(document.querySelectorAll('.el-menu-item,.el-sub-menu__title'),function(e){var t=e.textContent.replace(/\\s+/g,' ').trim();if(t&&!seen[t]){seen[t]=1;s.push(t);}});return '|nav='+s.join('/')+'|';})()"; }
path_qs()     { ab eval "(function(){return '|path='+location.pathname+'|qs='+location.search+'|';})()"; }
token_state() { ab eval "(function(){return '|token='+(localStorage.getItem('campus_market_token')?1:0)+'|';})()"; }
review_btns() { ab eval "(function(){return '|rb='+[].filter.call(document.querySelectorAll('.trade-list .trade-card button'),function(b){return b.textContent.indexOf('去评价')>-1}).length+'|';})()"; }
card_hints()  { ab eval "(function(){return '|hints='+[].map.call(document.querySelectorAll('.trade-list .trade-card .trade-hint'),function(e){return e.textContent.trim()}).join('/')+'|';})()"; }
dialog_text() { ab eval "(function(){var d=document.querySelector('.el-dialog');return '|dlg='+(d?d.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }

click_text()  { ab eval "var e=[].slice.call(document.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_review_on() { ab eval "(function(){var cards=document.querySelectorAll('.trade-list .trade-card'); for(var i=0;i<cards.length;i++){var c=cards[i]; if(c.textContent.indexOf('$1')>-1){var b=[].slice.call(c.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('去评价')>-1}); if(b){b.click();return 'hit';}}} return 'miss';})();"; }
click_rate()  { ab eval "var items=document.querySelectorAll('.el-dialog .el-rate__item'); var it=items[$1-1]; if(it)it.click();"; }

login() {
  ab eval 'localStorage.clear();' >/dev/null
  ab open "$BASE/login" >/dev/null; sleep 2
  ab type 'input[placeholder="请输入用户名"]' "$1" >/dev/null
  ab type 'input[type="password"]' "$PWD_" >/dev/null
  click_text "登录" >/dev/null
  local tk; tk="$(wait_fn token_state "|token=1|" 25)"
  echo "  登录 $1 → $(path_qs) $tk"
}

wait_fn() {
  local fn="$1" want="$2" t="${3:-20}" i=0 out=""
  while [ "$i" -lt "$((t*2))" ]; do
    # ab eval 的回读值带外层双引号（如 "|score=96|"），check() 是全等比较，
    # 必须在这里剥掉首尾引号（装置缺陷修复，2026-09-23：上一轮 6 条假失败全部源于此）
    out="$("$fn" | tr -d '\r' | sed -e 's/^"//' -e 's/"$//')"
    case "$out" in *"$want"*) printf '%s' "$out"; return 0;; esac
    sleep 0.5; i=$((i+1))
  done
  printf '%s' "$out"
}

# ================================================================ ① 未登录守卫
echo "== 1) 未登录直达 /profile（应被守卫带 redirect 送到登录页） =="
ab eval 'localStorage.clear();' >/dev/null
ab open "$BASE/profile"; sleep 2
PQ="$(wait_fn path_qs "|path=/login|" 15)"; echo "  $PQ"
contains "$PQ" "|path=/login|" "未登录直达 /profile 应被守卫改写到登录页"
contains "$PQ" "redirect" "守卫应带上 redirect 参数"
ab screenshot "$SHOT/01-profile-guard-redirect.png"

# ================================================================ ② 卖家：预置 1★ 后应为 98
echo "== 2) 卖家登录 → 个人中心「我的信誉」应显示 $SSB 分（seed 预置的 1★） =="
login "$SELLER"
ab open "$BASE/profile"; sleep 1
SC="$(wait_fn score_text "|score=$SSB|" 25)"; echo "  $SC"
check "$SC" "|score=$SSB|" "卖家信誉分应为 $SSB（100 - 2）"
CD="$(credit_text)"; echo "  $CD"
contains "$CD" "收到评价 $SRB" "卖家收到评价数应为 $SRB"
contains "$CD" "平均分 1.0" "卖家平均分应为 1.0"
contains "$CD" "差评 $SBB" "卖家差评数应为 $SBB"
contains "$CD" "完成交易 $CT" "卖家完成交易数应为 $CT"
ab screenshot "$SHOT/02-seller-credit-98.png"

# ================================================================ ③ 买家：评价别人不影响自己
echo "== 3) 买家登录 → 信誉分恒为 $BS（他只发出评价，没收到过） =="
login "$BUYER"
ab open "$BASE/profile"; sleep 1
SC2="$(wait_fn score_text "|score=$BS|" 25)"; echo "  $SC2"
check "$SC2" "|score=$BS|" "买家信誉分应恒为 $BS（评价别人不影响自己）"
CD2="$(credit_text)"; echo "  $CD2"
contains "$CD2" "收到评价 $BR" "买家收到评价数应为 $BR"
contains "$CD2" "平均分 暂无" "买家未收到评价 → 平均分显示「暂无」"
contains "$CD2" "完成交易 $CT" "买家完成交易数应为 $CT"
ab screenshot "$SHOT/03-buyer-credit-100.png"

# ================================================================ ④ 买家在 UI 上给 T1 打 1★
echo "== 4) 买家在「我的交易」给 T1 打 1★ → 提交 =="
ab open "$BASE/trades"; sleep 1
RB="$(wait_fn review_btns "|rb=1|" 25)"; echo "  $RB"
check "$RB" "|rb=1|" "T1 应出现「去评价」按钮（T2 已评过不再出现）"
HIT="$(click_review_on "$T1NO")"; echo "  命中去评价按钮: $HIT"
DLG="$(wait_fn dialog_text "提交评价" 20)"; echo "  $DLG"
contains "$DLG" "提交评价" "点击后弹出评价弹窗"
click_rate 1
click_text "提交评价"
HINTS="$(wait_fn card_hints "我已评价" 20)"; echo "  $HINTS"
contains "$HINTS" "我已评价" "提交后卡片出现「我已评价」"
ab screenshot "$SHOT/04-buyer-rates-t1.png"

# ================================================================ ⑤ 核心闭环：卖家分数 98 → 96
echo "== 5) 重新登录卖家 → 信誉分应由 $SSB 变为 $SSA（评价驱动重算） =="
login "$SELLER"
ab open "$BASE/profile"; sleep 1
SC3="$(wait_fn score_text "|score=$SSA|" 25)"; echo "  $SC3"
check "$SC3" "|score=$SSA|" "第二个 1★ 后卖家应为 $SSA 分（$SSB - 2）"
CD3="$(credit_text)"; echo "  $CD3"
contains "$CD3" "收到评价 $SRA" "卖家收到评价数应变为 $SRA"
contains "$CD3" "差评 $SBA" "卖家差评数应变为 $SBA"
contains "$CD3" "平均分 1.0" "两条都是 1★ → 平均分仍为 1.0"
ab screenshot "$SHOT/05-seller-credit-96.png"

# ================================================================ ⑥ 零交易账号
echo "== 6) 零交易账号 → $FS 分、收到评价 $FR、完成交易 $FC =="
login "$FRESH"
ab open "$BASE/profile"; sleep 1
SC4="$(wait_fn score_text "|score=$FS|" 25)"; echo "  $SC4"
check "$SC4" "|score=$FS|" "零交易账号应为满分 $FS"
CD4="$(credit_text)"; echo "  $CD4"
contains "$CD4" "收到评价 $FR" "零交易账号收到评价 $FR"
contains "$CD4" "完成交易 $FC" "零交易账号完成交易 $FC"
contains "$CD4" "平均分 暂无" "零交易账号平均分显示「暂无」"
ab screenshot "$SHOT/06-fresh-credit-100.png"

# ================================================================ ⑦ 非回归：导航
echo "== 7) 导航非回归（既有条目仍在） =="
NAV="$(wait_fn nav_text "我的交易" 25)"; echo "  $NAV"
contains "$NAV" "我的商品" "导航·既有「我的商品」仍在"
contains "$NAV" "我的收藏" "导航·既有「我的收藏」仍在"
contains "$NAV" "我的交易" "导航·P12「我的交易」仍在"
contains "$NAV" "我的评价" "导航·P13「我的评价」仍在"
ab screenshot "$SHOT/07-nav-non-regression.png"

ab close --all >/dev/null 2>&1

echo "===== P14 E2E 结果：$PASS 通过 / $FAIL 失败 — 截图见 $SHOT ====="
[ "$FAIL" = "0" ] && exit 0 || exit 1
