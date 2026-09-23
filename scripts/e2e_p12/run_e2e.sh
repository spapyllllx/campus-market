#!/usr/bin/env bash
# P12「我的交易」—— 浏览器 E2E 驱动脚本（scripts/e2e_p12/run_e2e.sh）。
#
# 前置：
#   1) 后端在 8081 运行（且是**含 P12 多值 status** 的代码）：cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run
#   2) 前端在 5173 运行（**必须 5173**：后端 CORS 只放行 localhost:5173 / 127.0.0.1:5173）：
#      cd frontend && <managed-node> node_modules/vite/bin/vite.js   （本机 npm run dev 被沙箱拦截，见项目纪要）
#   3) 已播种数据：python scripts/e2e_p12/seed.py
#
# 运行：bash scripts/e2e_p12/run_e2e.sh
# 产物：同目录 01~13 截图；跑完 python scripts/e2e_p12/cleanup.py 清理。
#
# 覆盖（P12 开工指令 §八 交付要求逐条对齐）：
#   §八-1  经导航进入「我的交易」，列表非空且**按创建时间倒序**（断言首条 = 造数里最新那笔的 tradeNo）
#   §八-2  role 筛选：我发起的 / 我收到的（用卡片上的对端标签「卖家 / 买家」判身份）
#   §八-3  status 筛选：切档后**断言状态中文**（不比对枚举名）
#   §八-4  组合筛选：role + status 同时生效（1 + 3 == 全部「进行中」的 4）
#   §八-5  分页：12 笔 > pageSize(10) → 第 2 页存在且与第 1 页不重复
#   §八-6  空态：切到必然为空的组合 → 出现空态文案（不是白屏）
#   §八-7  动作：在列表页让卖家点「确认交易」→ 卡片状态中文 待确认 → 已接受（验证 TradeCard + @changed 刷新链路）
#   §八-8  非回归（P11 C-6 口径）：导航旧项仍在；/trades 未登录直达被守卫带 redirect；
#          商品详情页「收藏商品 / 联系卖家 / 发起交易」三按钮仍在；且新加的交易记录链接与之**共存**
#   附：筛选变化必须把页码重置为 1（否则从第 2 页切档会拿到空列表，看起来像"筛选坏了"）
#
# 本机约定（实测坑，详见 docs/环境与工具约定.md）：
# - **所有传给 node / python 的路径必须是 Windows 风格**（C:/...）：用 cygpath -m 转换；
# - 点击一律 eval + 原生 .click()（CLI 的 :has-text 选择器在本版本不生效）；
# - 整个流程必须在**同一个 shell** 里跑完（agent-browser daemon 跨 Bash 调用会断连）；
# - eval 的返回值可能被多包一层引号 → 断言一律用 `|key=value|` 分隔形态 + `contains`，
#   不做"整串相等"，避免引号问题被误读成"页面坏了"；
# - **等待一律用轮询（wait_fn）而不是固定 sleep**：首次访问时 Vite dev server 要现场编译
#   该路由的 chunk，冷启动比热访问慢一个数量级 —— 固定 sleep 会把"还没编译完"误报成"功能坏了"
#   （P12 首轮 E2E 实测：3 秒不够，白白产出 8 条假失败）。
# - 从 python 读回的期望值必须 `tr -d '\r'`：Windows 下 python 的 print 写的是 CRLF，
#   `read` 只吃掉 \n，**最后一个变量**会带上 \r → 断言永远不等（P12 首轮实战踩到）。
# - **断言导航不能只读 `.nav-menu` 子树**：el-menu 的 ellipsis 折叠会把项搬进被 teleport 的「…」弹层
#   （首页 `/` 上尤其明显），要按整文档收集菜单项 —— 见下面 nav_text 的注释。
# - **登录判据用 localStorage 令牌（token_state），不要用"导航出现某文案"**：导航折叠会让它空等。

set -u

# --- 0) 补齐 coreutils（cygpath 在 PortableGit 的 usr/bin 里） ---
_PORTABLE_GIT="/c/Users/spapy/.workbuddy/binaries/PortableGit/versions/1.2.0/usr/bin"
[ -d "$_PORTABLE_GIT" ] && case ":$PATH:" in *":$_PORTABLE_GIT:"*) ;; *) export PATH="$_PORTABLE_GIT:$PATH" ;; esac

SELF="${BASH_SOURCE[0]}"
SHOT_LINUX="$(cd "${SELF%/*}" && pwd)"
ROOT_LINUX="$(cd "$SHOT_LINUX/../.." && pwd)"
SHOT="$(cygpath -m "$SHOT_LINUX" 2>/dev/null || echo "$SHOT_LINUX")"
SEED="$SHOT/seed.json"

if [ -z "${DB_PASSWORD:-}" ] && [ -f "$ROOT_LINUX/scripts/dev-env.sh" ]; then
  # shellcheck disable=SC1091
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
  echo "缺少 $SEED —— 先运行 python scripts/e2e_p12/seed.py"; exit 2
fi

# 从 seed.json 取期望值（期望值只在 seed.py 里定义一处，避免两处漂移）
read -r BUYER SELLER NEWNO ACTIONPROD EMPTYPROD DETAILPROD \
        C_ALL C_INIT C_RECV C_PROG C_PROG_INIT C_PROG_RECV C_DONE C_CANCEL C_P1 C_P2 \
  < <("$PY" -c "
import json
d=json.load(open(r'$SEED',encoding='utf-8'));e=d['expect']
print(d['buyer']['username'], d['seller']['username'], e['newestTradeNo'], e['actionProductId'],
      e['emptyCaseProductId'], e['detailProductId'], e['sellerAllTotal'], e['sellerInitiated'],
      e['sellerReceived'], e['inProgress'], e['inProgressInitiated'], e['inProgressReceived'],
      e['completed'], e['cancelled'], e['page1Cards'], e['page2Cards'])
" | tr -d '\r')

if [ -z "${NEWNO:-}" ]; then echo "[致命] 读不到 seed.json 的期望值：$SEED"; exit 2; fi
PWD_="Test@123456"
echo "查看者(卖家)=$SELLER 对端(买家)=$BUYER 基址=$BASE 截图目录=$SHOT"
echo "期望：全部=$C_ALL 发起=$C_INIT 收到=$C_RECV 进行中=$C_PROG($C_PROG_INIT+$C_PROG_RECV) 已完成=$C_DONE 已取消=$C_CANCEL 第1页=$C_P1 第2页=$C_P2"
echo "期望首条 tradeNo=$NEWNO"

# ---------------------------------------------------------------- eval 取值助手
# 统一返回 `|key=value|` 形态：既便于人读，也让 contains 断言不受外层引号影响
cards()     { ab eval "(function(){return '|cards='+document.querySelectorAll('.trade-list .trade-card').length+'|';})()"; }
statuses()  { ab eval "(function(){return '|st='+[].map.call(document.querySelectorAll('.trade-list .trade-card .el-tag'),function(e){return e.textContent.trim()}).join('/')+'|';})()"; }
peers()     { ab eval "(function(){var L=[].filter.call(document.querySelectorAll('.trade-list .trade-card .el-descriptions__label'),function(e){var t=e.textContent.trim();return t==='卖家'||t==='买家';});return '|peers='+L.map(function(e){return e.textContent.trim()}).join('/')+'|';})()"; }
nos()       { ab eval "(function(){return '|nos='+[].map.call(document.querySelectorAll('.trade-list .trade-card .trade-title'),function(e){return e.textContent.trim().replace('交易单 ','')}).join('/')+'|';})()"; }
first_no()  { ab eval "(function(){var e=document.querySelector('.trade-list .trade-card .trade-title');return '|first='+(e?e.textContent.trim().replace('交易单 ',''):'(none)')+'|';})()"; }
empty_desc(){ ab eval "(function(){var e=document.querySelector('.el-empty__description');return '|empty='+(e?e.textContent.trim():'(none)')+'|';})()"; }
pager()     { ab eval "(function(){var e=document.querySelector('.el-pagination');return '|total='+(e?e.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }
# 导航非回归断言用。**必须按整文档收集 + 去重**，不能只读 `.nav-menu` 子树：
# Element Plus 横向 el-menu 默认开 `ellipsis`，当布局尺寸瞬变时会把"放不下"的项搬进末端「…」子菜单，
# 而该子菜单的弹层被 teleport 到 `<body>` —— 于是 `.nav-menu` 里只剩前两项。
# P12 首轮实测（innerW=1262）：首页 `/` 上 `.nav-menu .el-menu-item` 只有「商品广场/发布闲置」，
# 而 `document.querySelectorAll('.el-menu-item')` 有全部 12 项；内页 `/trades` 上 7 项却完整。
# 该折叠**与宽度无关**（1600 同样折叠）、dispatch resize 也不恢复，是路由相关，不能靠"等"解决。
# 本应用只有 App.vue 一处 el-menu，故按整个文档收集菜单项文本即可稳定还原导航项集合。
nav_text()  { ab eval "(function(){var s=[],seen={};[].forEach.call(document.querySelectorAll('.el-menu-item,.el-sub-menu__title'),function(e){var t=e.textContent.replace(/\\s+/g,' ').trim();if(t&&!seen[t]){seen[t]=1;s.push(t);}});return '|nav='+s.join('/')+'|';})()"; }
actions_text(){ ab eval "(function(){var a=document.querySelector('.actions');return '|actions='+(a?a.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }
reclink()   { ab eval "(function(){var e=document.querySelector('.trade-record-link');return '|reclink='+(e?e.textContent.trim():'(none)')+'|';})()"; }
scope_chip(){ ab eval "(function(){var e=document.querySelector('.scope-row');return '|scope='+(e?e.textContent.replace(/\\s+/g,' ').trim():'(none)')+'|';})()"; }
path_qs()   { ab eval "(function(){return '|path='+location.pathname+'|qs='+location.search+'|';})()"; }
token_state(){ ab eval "(function(){return '|token='+(localStorage.getItem('campus_market_token')?1:0)+'|';})()"; }

click_text()   { ab eval "var e=[].slice.call(document.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_tab()    { ab eval "var e=[].slice.call(document.querySelectorAll('.el-tabs__item')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_role()   { ab eval "var e=[].slice.call(document.querySelectorAll('.filter-row .el-radio-button__inner')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
click_card_btn(){ ab eval "var c=document.querySelector('.trade-list .trade-card'); if(c){var b=[].slice.call(c.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(b)b.click();}"; }
click_next()   { ab eval "var e=document.querySelector('.el-pagination .btn-next'); if(e)e.click();"; }
click_prev()   { ab eval "var e=document.querySelector('.el-pagination .btn-prev'); if(e)e.click();"; }

# 轮询等待：反复调用某个取值函数，直到结果里含期望串（或超时）。
# 用途：把"还没渲染好/还在现场编译"与"真的错了"分开 —— 后者会超时并原样返回，断言照样红。
wait_fn() { # $1=取值函数名 $2=期望子串 $3=超时秒
  local fn="$1" want="$2" t="${3:-20}" i=0 out=""
  while [ "$i" -lt "$((t*2))" ]; do
    out="$("$fn")"
    case "$out" in *"$want"*) printf '%s' "$out"; return 0;; esac
    sleep 0.5; i=$((i+1))
  done
  printf '%s' "$out"
}

login() {
  ab eval 'localStorage.clear();' >/dev/null
  ab open "$BASE/login" >/dev/null; sleep 2
  ab type 'input[placeholder="请输入用户名"]' "$1" >/dev/null
  ab type 'input[type="password"]' "$PWD_" >/dev/null
  click_text "登录" >/dev/null
  # 等"已登录"成立：以 localStorage 里的令牌为准自证（P9 教训：只等"表单提交了"是不够的）。
  # **不再**拿"导航渲染出个人中心"当判据 —— 首页 `/` 上 el-menu 可能处于 ellipsis 折叠态
  # （详见 nav_text 注释），会造成 25s 空等、并被误读成"登录后导航没渲染"。
  local tk; tk="$(wait_fn token_state "|token=1|" 25)"
  echo "  登录 $1 → $(path_qs) $tk"
}

# ================================================================ ① 非回归：未登录直达 /trades 被守卫拦下
echo "== 1) 未登录直达 /trades（应被守卫带 redirect 送到登录页） =="
ab eval 'localStorage.clear();' >/dev/null
ab open "$BASE/trades"; sleep 2
PQ="$(wait_fn path_qs "|path=/login|" 15)"; echo "  $PQ"
contains "$PQ" "|path=/login|" "未登录直达 /trades 应被守卫改写到登录页"
contains "$PQ" "redirect" "守卫应带上 redirect 参数（登录后能回到原页）"
contains "$PQ" "trades" "redirect 应指向 /trades"
ab screenshot "$SHOT/01-trades-guard-redirect.png"

# ================================================================ ② 非回归：游客商品详情三按钮仍在
echo "== 2) 游客商品详情（P11 C-6 口径：断言旧按钮仍在） =="
ab open "$BASE/products/$DETAILPROD"; sleep 3
ACT="$(wait_fn actions_text "收藏商品" 20)"; echo "  $ACT"
contains "$ACT" "收藏商品" "游客商品详情·P6 收藏按钮仍在"
contains "$ACT" "联系卖家" "游客商品详情·P10 联系卖家按钮仍在"
contains "$ACT" "发起交易" "游客商品详情·P11 发起交易按钮仍在"
RE="$(reclink)"; echo "  $RE"
contains "$RE" "reclink=(none)" "未登录不显示交易记录链接（避免点了就被弹去登录）"
ab screenshot "$SHOT/02-product-guest-actions.png"

# ================================================================ ③ 登录 + 导航 + 倒序 + 总数
echo "== 3) 卖家登录 → 导航进入「我的交易」 =="
login "$SELLER"
NAV="$(wait_fn nav_text "我的交易" 25)"; echo "  $NAV"
contains "$NAV" "我的商品" "导航·既有「我的商品」仍在"
contains "$NAV" "我的收藏" "导航·既有「我的收藏」仍在"
contains "$NAV" "我的消息" "导航·既有「我的消息」仍在"
contains "$NAV" "我的交易" "导航·P12 新增「我的交易」"
ab open "$BASE/trades"; sleep 1
C="$(wait_fn cards "|cards=$C_P1|" 30)"; echo "  第 1 页 $C"
contains "$C" "|cards=$C_P1|" "默认（全部）第 1 页卡片数"
FN="$(wait_fn first_no "|first=$NEWNO|" 20)"; echo "  首条 $FN"
contains "$FN" "|first=$NEWNO|" "列表按创建时间倒序：首条 = 造数里最新那笔的 tradeNo"
contains "$(wait_fn pager "共 $C_ALL 条" 20)" "共 $C_ALL 条" "分页器总数 = 我参与的交易总数"
ab screenshot "$SHOT/03-trades-all-page1.png"

# ================================================================ ④ 分页
echo "== 4) 分页：第 2 页存在且与第 1 页不重复 =="
P1NOS="$(nos)"
click_next
C2="$(wait_fn cards "|cards=$C_P2|" 20)"; echo "  第 2 页 $C2"
contains "$C2" "|cards=$C_P2|" "第 2 页卡片数"
P2NOS="$(nos)"; echo "  $P2NOS"
ab screenshot "$SHOT/04-trades-page2.png"
# 逐条检查第 2 页的 tradeNo 都不在第 1 页里（"不重复"的确定性判据）
# 注：eval 的返回值可能被外层包一层引号 → 先 tr -d '"' 再切分
P1RAW="$(printf '%s' "$P1NOS" | tr -d '"')"
DUP=0
for no in $(printf '%s' "$P2NOS" | tr -d '"' | sed -E 's/^\|nos=//; s/\|$//' | tr '/' ' '); do
  case "$P1RAW" in *"$no"*) DUP=$((DUP+1));; esac
done
check "$DUP" "0" "第 2 页与第 1 页无重复卡片"
click_prev
contains "$(wait_fn cards "|cards=$C_P1|" 20)" "|cards=$C_P1|" "返回第 1 页"

# ================================================================ ⑤ status 档（断言状态中文）
echo "== 5) status 档位（断言状态中文，不比对枚举名） =="
click_tab "进行中"
contains "$(wait_fn cards "|cards=$C_PROG|" 20)" "|cards=$C_PROG|" "「进行中」档卡片数"
ST="$(wait_fn statuses "|st=待确认/已接受/交易中/已接受|" 20)"; echo "  $ST"
contains "$ST" "|st=待确认/已接受/交易中/已接受|" "「进行中」档只含 待确认/已接受/交易中 且按时间倒序"
notcontains "$ST" "已完成" "「进行中」档不含 已完成"
notcontains "$ST" "已取消" "「进行中」档不含 已取消"
ab screenshot "$SHOT/05-trades-in-progress.png"
click_tab "已完成"
contains "$(wait_fn cards "|cards=$C_DONE|" 20)" "|cards=$C_DONE|" "「已完成」档卡片数"
contains "$(wait_fn statuses "|st=已完成" 20)" "|st=已完成/已完成/已完成/已完成/已完成|" "「已完成」档全部为 已完成"
click_tab "已取消"
contains "$(wait_fn cards "|cards=$C_CANCEL|" 20)" "|cards=$C_CANCEL|" "「已取消」档卡片数"
contains "$(wait_fn statuses "|st=已取消" 20)" "|st=已取消/已取消/已取消|" "「已取消」档全部为 已取消"
click_tab "全部"
contains "$(wait_fn cards "|cards=$C_P1|" 20)" "|cards=$C_P1|" "回到「全部」档"
ab screenshot "$SHOT/06-trades-completed-tab.png"

# ================================================================ ⑥ role 档
echo "== 6) role 档（用卡片的对端标签判身份：发起→对端是卖家；收到→对端是买家） =="
click_role "我发起的"
contains "$(wait_fn cards "|cards=$C_INIT|" 20)" "|cards=$C_INIT|" "「我发起的」卡片数"
PE="$(wait_fn peers "|peers=卖家/卖家/卖家|" 20)"; echo "  $PE"
contains "$PE" "|peers=卖家/卖家/卖家|" "「我发起的」全部显示对端=卖家"
notcontains "$PE" "买家" "「我发起的」不含对端=买家的卡片"
ab screenshot "$SHOT/07-trades-initiated.png"
click_role "我收到的"
contains "$(wait_fn cards "|cards=$C_RECV|" 20)" "|cards=$C_RECV|" "「我收到的」卡片数"
contains "$(wait_fn peers "|peers=买家" 20)" "|peers=买家/买家/买家/买家/买家/买家/买家/买家/买家|" "「我收到的」全部显示对端=买家"
click_role "全部"
contains "$(wait_fn cards "|cards=$C_P1|" 20)" "|cards=$C_P1|" "回到 role=全部"

# ================================================================ ⑦ 组合筛选（role × status）
echo "== 7) 组合筛选：role + status 同时生效 =="
click_role "我发起的"; click_tab "进行中"
CI="$(wait_fn cards "|cards=$C_PROG_INIT|" 20)"; echo "  我发起的∩进行中 $CI"
contains "$CI" "|cards=$C_PROG_INIT|" "role=发起的 ∩ status=进行中"
contains "$(wait_fn statuses "|st=已接受|" 20)" "|st=已接受|" "组合档里的状态中文"
ab screenshot "$SHOT/08-trades-combined.png"
click_role "我收到的"
CR="$(wait_fn cards "|cards=$C_PROG_RECV|" 20)"; echo "  我收到的∩进行中 $CR"
contains "$CR" "|cards=$C_PROG_RECV|" "role=收到的 ∩ status=进行中"
# 组合一致性：两个 role 的"进行中"之和 == 不区分 role 的"进行中"
check "$((C_PROG_INIT + C_PROG_RECV))" "$C_PROG" "组合筛选之和 == 全部「进行中」"
click_role "全部"; click_tab "全部"
wait_fn cards "|cards=$C_P1|" 20 >/dev/null

# ================================================================ ⑧ 筛选变化重置页码
echo "== 8) 筛选变化必须把页码重置为 1（第 2 页切档不应拿到空列表） =="
click_next
contains "$(wait_fn cards "|cards=$C_P2|" 20)" "|cards=$C_P2|" "先走到第 2 页"
click_tab "已完成"
contains "$(wait_fn cards "|cards=$C_DONE|" 20)" "|cards=$C_DONE|" "第 2 页切「已完成」档仍拿到完整一页（证明页码已重置为 1）"
ab screenshot "$SHOT/09-trades-filter-resets-page.png"
click_tab "全部"; wait_fn cards "|cards=$C_P1|" 20 >/dev/null

# ================================================================ ⑨ 空态 + 参数 D（productId 收窄）
echo "== 9) 空态（必然为空的组合）与 productId 收窄 =="
ab open "$BASE/trades?productId=$EMPTYPROD"; sleep 1
SC="$(wait_fn scope_chip "只看该商品" 25)"; echo "  $SC"
contains "$SC" "只看该商品" "带 productId 进入时给出被收窄的提示"
contains "$(wait_fn cards "|cards=1|" 20)" "|cards=1|" "该商品名下只有 1 笔交易"
click_tab "进行中"
ED="$(wait_fn empty_desc "这个筛选条件下还没有交易" 20)"; echo "  $ED"
contains "$ED" "这个筛选条件下还没有交易" "空态文案（不是白屏）"
ab screenshot "$SHOT/10-trades-empty-state.png"
click_text "清空筛选"
contains "$(wait_fn cards "|cards=$C_P1|" 25)" "|cards=$C_P1|" "「清空筛选」后回到全部交易第 1 页"
contains "$(scope_chip)" "|scope=(none)|" "「清空筛选」后收窄提示消失"

# ================================================================ ⑩ 动作：列表页上卖家确认交易
echo "== 10) 列表页上让卖家点「确认交易」→ 状态中文应变为 已接受 =="
ab open "$BASE/trades"; sleep 1
BEFORE="$(wait_fn statuses "|st=待确认" 30)"; echo "  操作前首条 $BEFORE"
contains "$BEFORE" "|st=待确认" "操作前最新一笔为 待确认"
ab screenshot "$SHOT/11-trades-before-accept.png"
click_card_btn "确认交易"
AFTER="$(wait_fn statuses "|st=已接受" 20)"; echo "  操作后首条 $AFTER"
contains "$AFTER" "|st=已接受" "列表页点确认后首条状态中文变为 已接受"
contains "$(cards)" "|cards=$C_P1|" "重载后仍保持在第 1 页（未被重置/未白屏）"
ab screenshot "$SHOT/12-trades-after-accept.png"

# ================================================================ ⑪ 参数 D：详情页入口 → 交易记录页
echo "== 11) 商品详情页「查看该商品的交易记录」入口（并把旧按钮与新链接一起断言） =="
login "$BUYER"
ab open "$BASE/products/$DETAILPROD"; sleep 1
ACTB="$(wait_fn actions_text "收藏商品" 25)"; echo "  $ACTB"
contains "$ACTB" "收藏商品" "详情页·既有收藏按钮仍在"
contains "$ACTB" "联系卖家" "详情页·既有联系卖家按钮仍在"
contains "$ACTB" "发起交易" "详情页·既有发起交易按钮仍在"
REB="$(wait_fn reclink "查看该商品的交易记录" 20)"; echo "  $REB"
contains "$REB" "查看该商品的交易记录" "已登录时详情页显示交易记录链接（与上面三个旧按钮共存）"
ab screenshot "$SHOT/13-product-detail-record-link.png"
click_text "查看该商品的交易记录"
PQ2="$(wait_fn path_qs "|path=/trades|" 20)"; echo "  $PQ2"
contains "$PQ2" "|path=/trades|" "点击后跳到「我的交易」"
contains "$PQ2" "productId" "跳转带上了 productId（列表页据此收窄）"
contains "$(wait_fn cards "|cards=1|" 20)" "|cards=1|" "收窄后只剩该商品的交易"

ab close --all >/dev/null 2>&1

echo "===== P12 E2E 结果：$PASS 通过 / $FAIL 失败 — 截图见 $SHOT ====="
[ "$FAIL" = "0" ] && exit 0 || exit 1
