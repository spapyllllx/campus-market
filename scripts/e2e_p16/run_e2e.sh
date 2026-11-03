#!/usr/bin/env bash
# P16 全链路联调 —— 场景1（主链路）浏览器 E2E 驱动脚本（scripts/e2e_p16/run_e2e.sh）。
#
# 前置：
#   1) 后端在 8081 运行（含 P16 修复）：cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run
#   2) 前端在 5173 运行（必须 5173，后端 CORS 只放行 localhost:5173）：
#      cd frontend && C:/Users/spapy/.workbuddy/binaries/node/versions/22.22.2-3/node.exe node_modules/vite/bin/vite.js
#   3) 已播种数据：python scripts/e2e_p16/seed.py（造卖家 + 一件已在售商品）
#   4) 管理员口令从环境变量取（dev-env.sh 已从 docker/.env 加载），不写入任何文件
#
# 运行：bash scripts/e2e_p16/run_e2e.sh
# 产物：同目录 01~11 截图；跑完 python scripts/e2e_p16/cleanup.py 清理。
#
# 覆盖（P16 开工指令 §三 场景1：正常商品流程主链路）：
#   全新注册买家 → 登录 → 商品广场搜索 → 进入详情（三按钮齐备、卖家信誉可见）
#   → 收藏商品（已收藏 + 我的收藏可见）→ 联系卖家（跳转会话）
#   → 发起交易 → 卖家确认（已接受）→ 买家确认完成（已完成 / 商品售出）
#   → 双方评价（买 1★ / 卖 5★）→ 卖家信誉分更新为 98
#   → 管理员后台「审核历史」可见该商品的 AI 审核记录
#
# 本机约定（沿用 e2e_p12/p14/p15 实测坑）：
# - 所有传给 node 的路径用 Windows 风格（cygpath -m 转换）；
# - 点击一律 eval + 原生 .click()（CLI 的 :has-text 选择器在本版本不生效）；
# - 整个流程必须在同一 shell 跑完（agent-browser daemon 跨 Bash 调用会断连）；
# - eval 返回值可能被多包一层引号 → 用 |key=value| 形态 + contains，精确断言先 tr -d '"'；
# - 等待一律轮询（wait_fn）而非固定 sleep：Vite 首次编译某路由 chunk 比热访问慢一个量级；
# - 从 python 读回的期望值必须 tr -d '\r'（Windows CRLF）。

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

ADMIN_USER="${CAMPUS_ADMIN_USERNAME:-admin}"
ADMIN_PWD="${CAMPUS_ADMIN_PASSWORD:-}"
if [ -z "$ADMIN_PWD" ]; then
  echo "[致命] 缺少 CAMPUS_ADMIN_PASSWORD —— 先 source scripts/dev-env.sh"; exit 2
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
not_contains() { case "$1" in *"$2"*) FAIL=$((FAIL+1)); echo "  [FAIL] $3 不该含『$2』实际 $1";; *) PASS=$((PASS+1)); echo "  [PASS] $3 不含『$2』";; esac; }

if [ ! -f "$SEED" ]; then
  echo "缺少 $SEED —— 先运行 python scripts/e2e_p16/seed.py"; exit 2
fi

# 从 seed.json 取期望值（只在 seed.py 定义一处，避免两处漂移）
read -r TAG SELLER PID SC < <("$PY" -c "
import json
d=json.load(open(r'$SEED',encoding='utf-8'))
print(d['tag'], d['seller']['username'], d['expect']['productId'], d['expect']['sellerCreditAfterReview'])
" | tr -d '\r')

if [ -z "${PID:-}" ]; then echo "[致命] 读不到 seed.json 的期望值：$SEED"; exit 2; fi
STAMP="${TAG#E2EP16}"
BUYER="e2etp16buyer$STAMP"
PWD_="Test@123456"
echo "标的商品 id=$PID 关键字=$TAG | 卖家=$SELLER 买家(UI新注册)=$BUYER 管理员=$ADMIN_USER | 基址=$BASE 截图=$SHOT"
echo "期望：卖家被买家评 1★ 后信誉分 = $SC"
# 清理上一轮可能残留的截图，保证产物干净（不影响数据库，DB 由 cleanup.py 处理）
rm -f "$SHOT"/*.png 2>/dev/null

# ---------------------------------------------------------------- eval 取值助手
path_qs()   { ab eval "(function(){return '|path='+location.pathname+'|qs='+location.search+'|';})()"; }
token_state(){ ab eval "(function(){return '|token='+(localStorage.getItem('campus_market_token')?1:0)+'|';})()"; }
page_text()  { ab eval "(function(){var e=document.querySelector('.app-body');return '|page='+(e?e.textContent.replace(/\\s+/g,' '):'(none)')+'|';})()"; }
actions_text(){ ab eval "(function(){var a=document.querySelector('.actions');return '|actions='+(a?a.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }
nav_text()   { ab eval "(function(){var s=[],seen={};[].forEach.call(document.querySelectorAll('.el-menu-item,.el-sub-menu__title'),function(e){var t=e.textContent.replace(/\\s+/g,' ').trim();if(t&&!seen[t]){seen[t]=1;s.push(t);}});return '|nav='+s.join('/')+'|';})()"; }
credit_big(){ ab eval "(function(){var e=document.querySelector('.credit-score-big');return '|credit='+(e?e.textContent.trim():'(none)')+'|';})()"; }

click_text() { ab eval "var e=[].slice.call(document.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_tab()  { ab eval "var e=[].slice.call(document.querySelectorAll('.el-tabs__item')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
# 按选择器点击（迭代三 UI 重构后登录/注册页也带全局导航，页面上有多个「登录」按钮，
#  click_text「登录」会命中导航里的那个，必须按 .submit-btn 精确定位表单提交按钮）
click_sel()  { ab eval "var e=document.querySelector('$1'); if(e)e.click();"; }
click_card() { ab eval "var cards=[].slice.call(document.querySelectorAll('.product-card'));var c=cards.find(function(x){var t=x.querySelector('.title');return t&&t.textContent.indexOf('$1')>-1});if(c)c.click();"; }
# 选中 el-rate 第 $1 颗星（index = $1-1）
set_rate()   { local idx=$(( $1 - 1 )); ab eval "var items=document.querySelectorAll('.el-rate__item');if(items.length>$idx){items[$idx].click();}" >/dev/null; }

wait_fn() {
  local fn="$1" want="$2" t="${3:-20}" i=0 out=""
  while [ "$i" -lt "$((t*2))" ]; do
    out="$("$fn")"
    case "$out" in *"$want"*) printf '%s' "$out"; return 0;; esac
    sleep 0.5; i=$((i+1))
  done
  printf '%s' "$out"
}

# 登录（复用 e2e_p12 的 localStorage 令牌自证）
login() {
  ab eval 'localStorage.clear();' >/dev/null
  ab open "$BASE/login" >/dev/null; sleep 2
  ab type 'input[placeholder="请输入用户名"]' "$1" >/dev/null
  ab type 'input[type="password"]' "$2" >/dev/null
  click_sel ".submit-btn" >/dev/null
  local tk; tk="$(wait_fn token_state "|token=1|" 25)"
  echo "  登录 $1 → $(path_qs) $tk"
}

# UI 注册全新买家（场景1：全新注册用户走全链路）
register() {
  ab eval 'localStorage.clear();' >/dev/null
  ab open "$BASE/register" >/dev/null; sleep 2
  ab type 'input[placeholder="字母开头，3~20 位字母/数字/下划线"]' "$1" >/dev/null
  ab type 'input[placeholder="6~20 位"]' "$2" >/dev/null
  # 迭代三 UI 重构：确认密码框 placeholder 由「再次输入密码」改为「再次输入」
  ab type 'input[placeholder="再次输入"]' "$2" >/dev/null
  ab type 'input[placeholder="其他用户看到的名字"]' "$3" >/dev/null
  # 迭代三 UI 重构：提交按钮文案由「注册」改为「创建账号」，按 .submit-btn 点击更稳
  click_sel ".submit-btn" >/dev/null
  local pq; pq="$(wait_fn path_qs "|path=/login|" 15)"
  echo "  注册 $1 → $pq"
  contains "$pq" "|path=/login|" "注册成功后应跳转到登录页"
}

# 先打开一个合法页面，建立可访问 localStorage 的文档上下文
# （避免首次 eval localStorage 因 about:blank / 无文档而 SecurityError；e2e_p12 隐含依赖这一前提）
ab open "$BASE/" >/dev/null; sleep 2

# ================================================================ ① 全新买家注册 + 登录
echo "== 1) 全新买家 UI 注册 → 登录 =="
register "$BUYER" "$PWD_" "E2E主链路买家"
login "$BUYER" "$PWD_"

# ================================================================ ② 商品广场搜索 → 进入详情
echo "== 2) 商品广场搜索关键字 → 进入商品详情 =="
ab open "$BASE/" >/dev/null; sleep 2
ab type 'input[placeholder="搜索商品名称或描述"]' "$TAG" >/dev/null
click_text "搜索"
contains "$(wait_fn page_text "$TAG" 20)" "$TAG" "搜索结果页出现标的商品标题"
click_card "$TAG"
contains "$(wait_fn path_qs "|path=/products/$PID|" 15)" "|path=/products/$PID|" "点击卡片进入商品详情"
ACT="$(wait_fn actions_text "收藏商品" 20)"; echo "  $ACT"
contains "$ACT" "收藏商品" "详情页·收藏按钮存在"
contains "$ACT" "联系卖家" "详情页·联系卖家按钮存在"
contains "$ACT" "发起交易" "详情页·发起交易按钮存在"
contains "$(page_text)" "信誉分" "详情页·展示卖家信誉分"
ab screenshot "$SHOT/01-product-detail.png"

# ================================================================ ③ 收藏商品 → 我的收藏可见
echo "== 3) 收藏商品 → 我的收藏可见 =="
click_text "收藏商品"
contains "$(wait_fn actions_text "已收藏" 20)" "已收藏" "点击收藏后按钮变为『已收藏』"
ab open "$BASE/favorites" >/dev/null; sleep 2
contains "$(wait_fn page_text "$TAG" 20)" "$TAG" "我的收藏页出现该商品"
ab screenshot "$SHOT/02-favorites.png"

# ================================================================ ④ 联系卖家 → 跳转会话
echo "== 4) 联系卖家 → 跳转站内会话 =="
ab open "$BASE/products/$PID" >/dev/null; sleep 2
click_text "联系卖家"
PQ="$(wait_fn path_qs "|path=/conversations/" 15)"; echo "  $PQ"
contains "$PQ" "|path=/conversations/" "联系卖家应跳转至会话页（站内沟通链路打通）"
ab screenshot "$SHOT/03-contact.png"

# ================================================================ ⑤ 发起交易
echo "== 5) 发起交易 → 出现交易卡片（待确认） =="
ab open "$BASE/products/$PID" >/dev/null; sleep 2
click_text "发起交易"
# 交易创建后为 PENDING，卡片状态标签为「待确认」（按钮区仅显示「取消交易」，hint 被按钮挤掉，故断言状态标签）
contains "$(wait_fn page_text "待确认" 20)" "待确认" "发起交易后出现交易卡片（待确认 / PENDING）"
ab screenshot "$SHOT/04-start-trade.png"

# ================================================================ ⑥ 卖家确认 → 已接受 → 开始交易 → 交易中
echo "== 6) 卖家登录 → 确认交易（已接受）→ 开始交易（交易中） =="
login "$SELLER" "$PWD_"
ab open "$BASE/trades" >/dev/null; sleep 2
# 等待交易卡片出现后再点确认
wait_fn page_text "待确认" 20 >/dev/null
click_text "确认交易"
contains "$(wait_fn page_text "已接受" 20)" "已接受" "卖家确认后交易状态变为 已接受（ACCEPTED）"
ab screenshot "$SHOT/05-seller-accept.png"
# 后端状态机：ACCEPTED 需卖家「开始交易」推进到 TRADING，买家才能「确认完成」（TradeServiceImpl.start / complete）
click_text "开始交易"
contains "$(wait_fn page_text "交易中" 20)" "交易中" "卖家开始交易后状态变为 交易中（TRADING）"
ab screenshot "$SHOT/06-seller-start.png"

# ================================================================ ⑦ 买家确认完成 → 已完成 / 商品售出
echo "== 7) 买家登录 → 确认完成（已完成，商品售出） =="
login "$BUYER" "$PWD_"
ab open "$BASE/trades" >/dev/null; sleep 2
# 此时交易应处于 TRADING（卖家已「开始交易」），等卡片加载后买家确认完成
wait_fn page_text "交易中" 20 >/dev/null
click_text "确认完成"
contains "$(wait_fn page_text "已完成" 20)" "已完成" "买家确认完成后交易状态变为 已完成（COMPLETED）"
ab screenshot "$SHOT/07-buyer-complete.png"
# 交易完成应同步把商品置为 SOLD（后端 complete 同事务写 product.status=SOLD）。
# 买家视角看 SOLD 商品会被网关拦下（「尚未进入公开市场」），改用卖家（主人）视角断言「已售出」状态标签。
login "$SELLER" "$PWD_"
ab open "$BASE/products/$PID" >/dev/null; sleep 2
contains "$(wait_fn page_text "已售出" 15)" "已售出" "交易完成后商品状态应为 已售出（SOLD，卖家视角可见）"
ab screenshot "$SHOT/07b-product-sold.png"

# ================================================================ ⑧ 买家评价（1★）
echo "== 8) 买家对卖家评 1★ =="
# 步骤 7 末尾切到了卖家视角看「已售出」，这里先切回买家并回到交易页，再点「去评价」
login "$BUYER" "$PWD_"
ab open "$BASE/trades" >/dev/null; sleep 2
wait_fn page_text "去评价" 20 >/dev/null
click_text "去评价"
# 评价弹窗被 Element Plus 默认 teleport 到 body（不在 .app-body 内），page_text 看不到，这里等弹窗挂载
sleep 1.5
set_rate 1
ab type 'textarea[placeholder="说说这次交易的体验（选填，最多 500 字）"]' "货不对板" >/dev/null
click_text "提交评价"
contains "$(wait_fn page_text "我已评价" 20)" "我已评价" "买家评价后显示『我已评价』"
ab screenshot "$SHOT/08-buyer-review.png"

# ================================================================ ⑨ 卖家评价（5★）
echo "== 9) 卖家对买家评 5★ =="
login "$SELLER" "$PWD_"
ab open "$BASE/trades" >/dev/null; sleep 2
wait_fn page_text "去评价" 20 >/dev/null
click_text "去评价"
sleep 1.5
set_rate 5
ab type 'textarea[placeholder="说说这次交易的体验（选填，最多 500 字）"]' "好买家" >/dev/null
click_text "提交评价"
contains "$(wait_fn page_text "双方已评价" 20)" "双方已评价" "卖家评价后显示『双方已评价』"
ab screenshot "$SHOT/09-seller-review.png"

# ================================================================ ⑩ 卖家信誉分更新为 98
echo "== 10) 卖家个人中心·信誉分应为 98（被买家评 1★） =="
ab open "$BASE/profile" >/dev/null; sleep 2
CB="$(wait_fn credit_big "|credit=$SC|" 20)"; CB="${CB//\"/}"
echo "  $CB"
check "$CB" "|credit=$SC|" "卖家信誉分应为 $SC（100-2，买家评 1★ 触发后端重算）"
ab screenshot "$SHOT/10-seller-credit.png"

# ================================================================ ⑪ 管理员后台：审核历史可见该商品
echo "== 11) 管理员后台·审核历史可见该商品 AI 审核记录 =="
login "$ADMIN_USER" "$ADMIN_PWD"
ab open "$BASE/admin/audits" >/dev/null; sleep 2
click_tab "审核历史"
contains "$(wait_fn page_text "$TAG" 25)" "$TAG" "审核历史中出现标的商品标题（AI 审核记录可追溯）"
ab screenshot "$SHOT/11-admin-audit-history.png"

ab close --all >/dev/null 2>&1

echo "===== P16 场景1（主链路）E2E 结果：$PASS 通过 / $FAIL 失败 — 截图见 $SHOT ====="
[ "$FAIL" = "0" ] && exit 0 || exit 1
