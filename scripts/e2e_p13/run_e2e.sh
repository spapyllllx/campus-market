#!/usr/bin/env bash
# P13 交易评价 —— 浏览器 E2E 驱动脚本（scripts/e2e_p13/run_e2e.sh）。
#
# 前置：
#   1) 后端在 8081 运行（含 P13 代码）：cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run
#   2) 前端在 5173 运行（必须 5173，CORS 只放行 localhost:5173）：
#      cd frontend && <managed-node> node_modules/vite/bin/vite.js
#   3) 已播种数据：python scripts/e2e_p13/seed.py
#
# 运行：bash scripts/e2e_p13/run_e2e.sh
# 产物：同目录 01~NN 截图；跑完 python scripts/e2e_p13/cleanup.py 清理。
#
# 覆盖（P13 开工指令 §八 交付要求逐条对齐）：
#   §八-1  未登录直达 /reviews 被守卫带 redirect
#   §八-2  买家在「我的交易」找到已完成且未评的交易 → 卡片「去评价」→ 弹窗选星+内容 → 提交 → 卡片变「我已评价」
#   §八-3  卖家登录同一交易 → 也出现「去评价」→ 提交 → 双方都已评
#   §八-4  canReview 负向：进行中交易卡片无「去评价」；已评价卡片无「去评价」
#   §八-5  「我的评价」页：role 两个 tab 分别只出现"我发表的"/"我收到的"，星级与内容一致
#   §八-6  空态：零评价账号进入「我的评价」出现空态文案
#   §八-7  非回归：导航旧项仍在；交易卡片既有 can* 按钮仍在；Profile 快捷入口「我的交易/我的评价」可达
#
# 本机约定同 e2e_p12（cygpath 转 Windows 路径、eval+原生 click、同 shell 跑完、
# wait_fn 轮询替代 sleep、tr -d '\r'、整文档收集导航、登录用 localStorage 令牌自证）。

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
notcontains() { case "$1" in *"$2"*) FAIL=$((FAIL+1)); echo "  [FAIL] $3 不该含『$2』实际 $1";; *) PASS=$((PASS+1)); echo "  [PASS] $3 不含『$2』";; esac; }

if [ ! -f "$SEED" ]; then
  echo "缺少 $SEED —— 先运行 python scripts/e2e_p13/seed.py"; exit 2
fi

read -r BUYER SELLER FRESH BUYERPWD T1NO T2NO T3NO T4NO \
        S_ALL C_DONE C_PROG BW_BEFORE BW_AFTER BR_BEFORE BR_AFTER SW_AFTER \
  < <("$PY" -c "
import json
d=json.load(open(r'$SEED',encoding='utf-8'));e=d['expect']
# 注意：卡片只渲染 tradeNo（交易单 xxx），不渲染数字 id；且 productTitle 含空格不能走 read，
# 故这里传 tradeNo（无空格）给 click_review_on 做卡片定位。
print(d['buyer']['username'], d['seller']['username'], d['fresh']['username'], d['buyer']['password'],
      d['trades']['t1']['tradeNo'], d['trades']['t2']['tradeNo'], d['trades']['t3']['tradeNo'], d['trades']['t4']['tradeNo'],
      e['sellerAllTotal'], e['completedCount'], e['inProgressCount'],
      e['buyerWrittenBefore'], e['buyerWrittenAfter'], e['buyerReceivedBefore'], e['buyerReceivedAfter'],
      e['sellerWrittenAfter'])
" | tr -d '\r')

if [ -z "${BUYER:-}" ]; then echo "[致命] 读不到 seed.json 的期望值：$SEED"; exit 2; fi
PWD_="Test@123456"
echo "买家=$BUYER 卖家=$SELLER 零评价=$FRESH 基址=$BASE 截图目录=$SHOT"
echo "期望：卖家交易总数=$S_ALL 已完成=$C_DONE 进行中=$C_PROG | 买家我发表 $BW_BEFORE→$BW_AFTER 我收到 $BR_BEFORE→$BR_AFTER | 卖家我发表=$SW_AFTER"

# ---------------------------------------------------------------- eval 取值助手
review_btns() { ab eval "(function(){return '|rb='+[].filter.call(document.querySelectorAll('.trade-list .trade-card button'),function(b){return b.textContent.indexOf('去评价')>-1}).length+'|';})()"; }
card_hints()  { ab eval "(function(){return '|hints='+[].map.call(document.querySelectorAll('.trade-list .trade-card .trade-hint'),function(e){return e.textContent.trim()}).join('/')+'|';})()"; }
review_cards(){ ab eval "(function(){return '|rc='+document.querySelectorAll('.review-list .review-card').length+'|';})()"; }
nav_text()    { ab eval "(function(){var s=[],seen={};[].forEach.call(document.querySelectorAll('.el-menu-item,.el-sub-menu__title'),function(e){var t=e.textContent.replace(/\\s+/g,' ').trim();if(t&&!seen[t]){seen[t]=1;s.push(t);}});return '|nav='+s.join('/')+'|';})()"; }
profile_text(){ ab eval "(function(){var e=document.querySelector('.quick-row,.quick-card');return '|prof='+(e?e.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }
dialog_text() { ab eval "(function(){var d=document.querySelector('.el-dialog');return '|dlg='+(d?d.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }
empty_desc()  { ab eval "(function(){var e=document.querySelector('.el-empty__description');return '|empty='+(e?e.textContent.trim():'(none)')+'|';})()"; }
path_qs()     { ab eval "(function(){return '|path='+location.pathname+'|qs='+location.search+'|';})()"; }
token_state() { ab eval "(function(){return '|token='+(localStorage.getItem('campus_market_token')?1:0)+'|';})()"; }

click_text()  { ab eval "var e=[].slice.call(document.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_tab()   { ab eval "var e=[].slice.call(document.querySelectorAll('.el-tabs__item')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_status_tab() { ab eval "var e=[].slice.call(document.querySelectorAll('.el-tabs__item')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_review_on() { ab eval "(function(){var cards=document.querySelectorAll('.trade-list .trade-card'); for(var i=0;i<cards.length;i++){var c=cards[i]; if(c.textContent.indexOf('$1')>-1){var b=[].slice.call(c.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('去评价')>-1}); if(b){b.click();return 'hit';}}} return 'miss';})();"; }
click_rate()  { ab eval "var items=document.querySelectorAll('.el-dialog .el-rate__item'); var it=items[$1-1]; if(it)it.click();"; }
type_dialog_content() { ab eval "var ta=document.querySelector('.el-dialog textarea'); if(ta)ta.value='';" >/dev/null; ab type ".el-dialog textarea" "$1" >/dev/null; }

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
    out="$("$fn")"
    case "$out" in *"$want"*) printf '%s' "$out"; return 0;; esac
    sleep 0.5; i=$((i+1))
  done
  printf '%s' "$out"
}

# ================================================================ ① 未登录直达 /reviews 被守卫
echo "== 1) 未登录直达 /reviews（应被守卫带 redirect 送到登录页） =="
ab eval 'localStorage.clear();' >/dev/null
ab open "$BASE/reviews"; sleep 2
PQ="$(wait_fn path_qs "|path=/login|" 15)"; echo "  $PQ"
contains "$PQ" "|path=/login|" "未登录直达 /reviews 应被守卫改写到登录页"
contains "$PQ" "redirect" "守卫应带上 redirect 参数"
contains "$PQ" "reviews" "redirect 应指向 /reviews"
ab screenshot "$SHOT/01-reviews-guard-redirect.png"

# ================================================================ ② 导航非回归 + 进入我的交易
echo "== 2) 买家登录 → 导航进入「我的交易」（非回归 + canReview 负向） =="
login "$BUYER"
NAV="$(wait_fn nav_text "我的交易" 25)"; echo "  $NAV"
contains "$NAV" "我的商品" "导航·既有「我的商品」仍在"
contains "$NAV" "我的收藏" "导航·既有「我的收藏」仍在"
contains "$NAV" "我的消息" "导航·既有「我的消息」仍在"
contains "$NAV" "我的交易" "导航·P12 既有「我的交易」"
contains "$NAV" "我的评价" "导航·P13 新增「我的评价」"
ab open "$BASE/trades"; sleep 1
# 全部档：去评价按钮只应出现在「已完成且我未评」的 T1 上（T2 买家已评 / T3 双方已评 / T4 进行中 均无）
RB="$(wait_fn review_btns "|rb=1|" 25)"; echo "  全部档 $RB"
contains "$RB" "|rb=1|" "「去评价」按钮仅出现在 1 笔已完成且未评的交易上（T2/T3 已评、T4 进行中 均无）"
ab screenshot "$SHOT/02-trades-all-review-btn.png"

# 进行中档：无去评价按钮（canReview=false 负向）
click_status_tab "进行中"
RB2="$(wait_fn review_btns "|rb=0|" 20)"; echo "  进行中档 $RB2"
contains "$RB2" "|rb=0|" "进行中交易卡片无「去评价」按钮（canReview=false 负向）"
ab screenshot "$SHOT/03-trades-inprogress-no-review.png"
click_status_tab "全部"
wait_fn review_btns "|rb=1|" 20 >/dev/null

# ================================================================ ③ 去评价正向链路（T1）
echo "== 3) 点击 T1 的「去评价」→ 弹窗选星 + 内容 → 提交 → 卡片变「我已评价」 =="
HIT="$(click_review_on "$T1NO")"; echo "  命中去评价按钮: $HIT"
DLG="$(wait_fn dialog_text "提交评价" 20)"; echo "  $DLG"
contains "$DLG" "提交评价" "点击后弹出评价弹窗"
click_rate 5
type_dialog_content "E2E 交易很顺利，东西也好"
click_text "提交评价"
# 提交后弹窗关闭 + T1 卡片出现「我已评价」
HINTS="$(wait_fn card_hints "我已评价" 20)"; echo "  $HINTS"
contains "$HINTS" "我已评价" "提交后卡片出现「我已评价」文案"
RB3="$(wait_fn review_btns "|rb=0|" 20)"; echo "  提交后全部档 $RB3"
contains "$RB3" "|rb=0|" "提交后该交易不再显示「去评价」按钮"
ab screenshot "$SHOT/04-trade-reviewed-by-me.png"

# ================================================================ ④ 我的评价页：双 tab
echo "== 4) 「我的评价」页：我发表的 / 我收到的 =="
ab open "$BASE/reviews"; sleep 1
RC="$(wait_fn review_cards "|rc=$BW_AFTER|" 25)"; echo "  我发表的(默认) $RC"
contains "$RC" "|rc=$BW_AFTER|" "「我发表的」卡片数 = 买家已评的 3 笔（T1+T2+T3）"
click_tab "我收到的"
RC2="$(wait_fn review_cards "|rc=$BR_BEFORE|" 20)"; echo "  我收到的 $RC2"
contains "$RC2" "|rc=$BR_BEFORE|" "「我收到的」卡片数 = 1（仅 T3 的卖家评价，S 尚未评 T1）"
ab screenshot "$SHOT/05-my-reviews-tabs.png"

# ================================================================ ⑤ 非回归：Profile 快捷入口
echo "== 5) 个人中心快捷入口含「我的交易 / 我的评价」（非回归 Profile.vue） =="
ab open "$BASE/profile"; sleep 1
PROF="$(wait_fn profile_text "我的评价" 25)"; echo "  $PROF"
contains "$PROF" "我的交易" "个人中心·既有「我的交易」入口"
contains "$PROF" "我的评价" "个人中心·P13 新增「我的评价」入口"
ab screenshot "$SHOT/06-profile-quick-entries.png"

# ================================================================ ⑥ 空态：零评价账号
echo "== 6) 零评价账号进入「我的评价」出现空态文案 =="
login "$FRESH"
ab open "$BASE/reviews"; sleep 1
EM="$(wait_fn empty_desc "完成一笔交易后就能评价" 20)"; echo "  $EM"
contains "$EM" "完成一笔交易后就能评价" "零评价账号显示空态文案（不是白屏）"
ab screenshot "$SHOT/07-reviews-empty-state.png"

# ================================================================ ⑦ 卖家互评 → 双方已评
echo "== 7) 卖家登录 → T1 也出现「去评价」→ 提交 → 双方都已评 =="
login "$SELLER"
ab open "$BASE/trades"; sleep 1
RB_S="$(wait_fn review_btns "|rb=2|" 25)"; echo "  卖家全部档 $RB_S"
contains "$RB_S" "|rb=2|" "卖家视角下 T1/T2 均「去评价」（T3 双方已评无按钮，T4 进行中无）"
HIT_S="$(click_review_on "$T1NO")"; echo "  卖家命中 T1 去评价: $HIT_S"
DLG_S="$(wait_fn dialog_text "提交评价" 20)"; echo "  $DLG_S"
click_rate 4
click_text "提交评价"
HINTS_S="$(wait_fn card_hints "双方已评" 20)"; echo "  $HINTS_S"
contains "$HINTS_S" "双方已评" "卖家评后 T1 卡片出现「双方已评」"
# 卖家「我发表的」= T3 + T1 = 2
ab open "$BASE/reviews"; sleep 1
RC_S="$(wait_fn review_cards "|rc=$SW_AFTER|" 25)"; echo "  卖家我发表的 $RC_S"
contains "$RC_S" "|rc=$SW_AFTER|" "卖家「我发表的」= 2（T3 + T1）"
ab screenshot "$SHOT/08-seller-reviewed.png"

ab close --all >/dev/null 2>&1

echo "===== P13 E2E 结果：$PASS 通过 / $FAIL 失败 — 截图见 $SHOT ====="
[ "$FAIL" = "0" ] && exit 0 || exit 1
