#!/usr/bin/env bash
# P15 管理员数据统计 —— 浏览器 E2E 驱动脚本（scripts/e2e_p15/run_e2e.sh）。
#
# 前置：
#   1) 后端在 8081 运行（含 P15 代码）：cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run
#   2) 前端在 5173 运行（必须 5173，CORS 只放行 localhost:5173）
#   3) 已播种数据：python scripts/e2e_p15/seed.py（seed.json 里存了库实况期望值）
#   4) 管理员口令从环境变量取（dev-env.sh 已从 docker/.env 加载），不写入任何文件
#
# 运行：bash scripts/e2e_p15/run_e2e.sh
# 产物：同目录 01~05 截图；跑完 python scripts/e2e_p15/cleanup.py 清理。
#
# 覆盖：
#   1) 未登录直达 /admin/stats 被守卫带 redirect 送登录页
#   2) 普通用户登录 → 直达 /admin/stats 被守卫踢回首页（体验层守卫；后端另有双层 403）
#   3) 管理员登录 → 统计页各分组卡片渲染出数，数字 == seed.json 里的库实况期望
#   4) AI 审核统计区块有数（本轮播种恰好产生 1 条 AI 审核行 / 0 条人工行）
#   5) 非回归：管理员导航新增「数据统计」且旧项仍在；普通用户导航不出现「数据统计」
#
# 本机约定同 e2e_p12 / e2e_p13 / e2e_p14（cygpath 转 Windows 路径、eval+原生 click、
# 同 shell 跑完、wait_fn 轮询替代 sleep、tr -d '\r' 并剥引号、登录用 localStorage 令牌自证）。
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
not_contains() { case "$1" in *"$2"*) FAIL=$((FAIL+1)); echo "  [FAIL] $3 不应含『$2』实际 $1";; *) PASS=$((PASS+1)); echo "  [PASS] $3 不含『$2』";; esac; }

if [ ! -f "$SEED" ]; then
  echo "缺少 $SEED —— 先运行 python scripts/e2e_p15/seed.py"; exit 2
fi

read -r BUYER SELLER UT PT POS TT TC RT AI MR \
  < <("$PY" -c "
import json
d=json.load(open(r'$SEED',encoding='utf-8'));e=d['expect']
print(d['buyer']['username'], d['seller']['username'], e['userTotal'], e['productTotal'],
      e['productOnSale'], e['tradeTotal'], e['tradeCompleted'], e['reviewTotal'],
      e['aiAuditTotal'], e['manualReviewCount'])
" | tr -d '\r')

if [ -z "${BUYER:-}" ]; then echo "[致命] 读不到 seed.json 的期望值：$SEED"; exit 2; fi
BUYER_PWD="Test@123456"
echo "买家=$BUYER 卖家=$SELLER 管理员=$ADMIN_USER 基址=$BASE 截图目录=$SHOT"
echo "库实况期望：userTotal=$UT productTotal=$PT onSale=$POS tradeTotal=$TT completed=$TC reviewTotal=$RT aiTotal=$AI manual=$MR"

# ---------------------------------------------------------------- eval 取值助手
path_qs()    { ab eval "(function(){return '|path='+location.pathname+'|qs='+location.search+'|';})()"; }
token_state(){ ab eval "(function(){return '|token='+(localStorage.getItem('campus_market_token')?1:0)+'|';})()"; }
page_text()  { ab eval "(function(){var e=document.querySelector('.app-body');return '|page='+(e?e.textContent.replace(/\\s+/g,' '):'(none)')+'|';})()"; }
nav_text()   { ab eval "(function(){var s=[],seen={};[].forEach.call(document.querySelectorAll('.el-menu-item,.el-sub-menu__title'),function(e){var t=e.textContent.replace(/\\s+/g,' ').trim();if(t&&!seen[t]){seen[t]=1;s.push(t);}});return '|nav='+s.join('/')+'|';})()"; }
# 按卡片标签取数值：stat_val 用户总数 → '|v=5|'
stat_val()   { ab eval "(function(){var cs=document.querySelectorAll('.stat-card');for(var i=0;i<cs.length;i++){var l=cs[i].querySelector('.stat-label');var v=cs[i].querySelector('.stat-value');if(l&&v&&l.textContent.trim()==='$1')return '|v='+v.textContent.trim()+'|';}return '|v=(none)|';})()"; }
# wait_fn 只支持（函数名, 期望值）两个参数，带空格的标签必须包成无参包装函数
sv_user_total()     { stat_val 用户总数; }
sv_product_total()  { stat_val 商品总数; }
sv_on_sale()        { stat_val 在售商品; }
sv_trade_total()    { stat_val 交易总数; }
sv_trade_completed(){ stat_val 完成交易; }
sv_review_total()   { stat_val 评价总数; }
sv_ai_total()       { stat_val "AI 审核总量"; }
sv_manual()         { stat_val 人工复核次数; }

click_text() { ab eval "var e=[].slice.call(document.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }

login() {
  ab eval 'localStorage.clear();' >/dev/null
  ab open "$BASE/login" >/dev/null; sleep 2
  ab type 'input[placeholder="请输入用户名"]' "$1" >/dev/null
  ab type 'input[type="password"]' "$2" >/dev/null
  click_text "登录" >/dev/null
  local tk; tk="$(wait_fn token_state "|token=1|" 25)"
  echo "  登录 $1 → $(path_qs) $tk"
}

wait_fn() {
  local fn="$1" want="$2" t="${3:-20}" i=0 out=""
  while [ "$i" -lt "$((t*2))" ]; do
    # ab eval 的回读值带外层双引号（如 "|v=5|"），check() 是全等比较，
    # 必须在这里剥掉首尾引号（沿用 e2e_p14 修复过的装置写法，勿动）
    out="$("$fn" | tr -d '\r' | sed -e 's/^"//' -e 's/"$//')"
    case "$out" in *"$want"*) printf '%s' "$out"; return 0;; esac
    sleep 0.5; i=$((i+1))
  done
  printf '%s' "$out"
}

# ================================================================ ① 未登录守卫
echo "== 1) 未登录直达 /admin/stats（应被守卫带 redirect 送到登录页） =="
ab eval 'localStorage.clear();' >/dev/null
ab open "$BASE/admin/stats"; sleep 2
PQ="$(wait_fn path_qs "|path=/login|" 15)"; echo "  $PQ"
contains "$PQ" "|path=/login|" "未登录直达 /admin/stats 应被守卫改写到登录页"
contains "$PQ" "redirect" "守卫应带上 redirect 参数"
ab screenshot "$SHOT/01-admin-stats-guard-redirect.png"

# ================================================================ ② 普通用户被踢回首页
echo "== 2) 普通用户（买家）直达 /admin/stats（体验层守卫应踢回首页） =="
login "$BUYER" "$BUYER_PWD"
ab open "$BASE/admin/stats"; sleep 2
PQ2="$(wait_fn path_qs "|path=/|" 15)"; echo "  $PQ2"
contains "$PQ2" "|path=/|" "普通用户直达 /admin/stats 应被守卫踢回首页"
ab screenshot "$SHOT/02-user-redirect-home.png"

# ================================================================ ③ 管理员：统计页数字 == 库实况
echo "== 3) 管理员登录 → 统计页数字应等于库实况（userTotal=$UT …） =="
login "$ADMIN_USER" "$ADMIN_PWD"
ab open "$BASE/admin/stats"
PT_="$(wait_fn page_text "用户总数" 25)"; echo "  页面含统计标签: ${PT_:0:60}…"
contains "$PT_" "用户总数" "统计页应渲染「用户总数」卡片"
V="$(wait_fn sv_user_total "|v=$UT|" 25)"; echo "  $V"
check "$V" "|v=$UT|" "页面·用户总数 应等于库实况 $UT"
V="$(wait_fn sv_product_total "|v=$PT|" 25)"; echo "  $V"
check "$V" "|v=$PT|" "页面·商品总数 应等于库实况 $PT"
V="$(wait_fn sv_on_sale "|v=$POS|" 25)"; echo "  $V"
check "$V" "|v=$POS|" "页面·在售商品 应等于库实况 $POS（AI 审核通过在售）"
V="$(wait_fn sv_trade_total "|v=$TT|" 25)"; echo "  $V"
check "$V" "|v=$TT|" "页面·交易总数 应等于库实况 $TT"
V="$(wait_fn sv_trade_completed "|v=$TC|" 25)"; echo "  $V"
check "$V" "|v=$TC|" "页面·完成交易 应等于库实况 $TC"
V="$(wait_fn sv_review_total "|v=$RT|" 25)"; echo "  $V"
check "$V" "|v=$RT|" "页面·评价总数 应等于库实况 $RT"
ab screenshot "$SHOT/03-admin-stats-cards.png"

# ================================================================ ④ AI 审核统计区块
echo "== 4) AI 审核统计区块（本轮播种恰好 1 条 AI 行 / 0 条人工行） =="
V="$(wait_fn sv_ai_total "|v=$AI|" 25)"; echo "  $V"
check "$V" "|v=$AI|" "页面·AI 审核总量 应等于库实况 $AI"
V="$(wait_fn sv_manual "|v=$MR|" 25)"; echo "  $V"
check "$V" "|v=$MR|" "页面·人工复核次数 应等于库实况 $MR"
PAGE="$(page_text)"; echo "  ${PAGE:0:80}…"
contains "$PAGE" "AI 自动通过" "页面应有 AI 自动通过卡片"
contains "$PAGE" "信誉分布" "页面应有信誉分布区块"
ab screenshot "$SHOT/04-admin-stats-ai-section.png"

# ================================================================ ⑤ 非回归：导航
echo "== 5) 导航非回归（管理员新增「数据统计」且旧项仍在；普通用户不可见） =="
NAV="$(wait_fn nav_text "数据统计" 25)"; echo "  $NAV"
contains "$NAV" "数据统计" "管理员导航·P15「数据统计」已出现"
contains "$NAV" "商品审核" "管理员导航·既有「商品审核」仍在"
contains "$NAV" "分类管理" "管理员导航·既有「分类管理」仍在"
ab screenshot "$SHOT/05-admin-nav-non-regression.png"

# 普通用户重新登录 → 导航不应出现数据统计
login "$SELLER" "$BUYER_PWD"
NAV2="$(wait_fn nav_text "我的交易" 25)"; echo "  $NAV2"
not_contains "$NAV2" "数据统计" "普通用户导航不应出现「数据统计」"
ab screenshot "$SHOT/06-user-nav-no-stats.png"

ab close --all >/dev/null 2>&1

echo "===== P15 E2E 结果：$PASS 通过 / $FAIL 失败 — 截图见 $SHOT ====="
[ "$FAIL" = "0" ] && exit 0 || exit 1
