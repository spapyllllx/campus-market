#!/usr/bin/env bash
# P11 交易申请与状态流转 —— 浏览器 E2E 驱动脚本（scripts/e2e_p11/run_e2e.sh）。
#
# 前置：
#   1) 后端在 8081 运行：cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run
#   2) 前端在 5173 运行：cd frontend && npm run dev   （**必须 5173**：
#      后端 CORS 只放行 http://localhost:5173 / http://127.0.0.1:5173，见 SecurityConfig）
#   3) 已播种数据：python scripts/e2e_p11/seed.py
#
# 运行：bash scripts/e2e_p11/run_e2e.sh
# 产物：同目录 01~07 截图 + 末尾 DB 断言；跑完 python scripts/e2e_p11/cleanup.py 清理。
#
# 覆盖的真实点击流（验证 P11 前端接线，不改状态机口径）：
#   买家在商品详情「发起交易」→ 卡片=待确认（等待卖家确认）
#   → 卖家在同一商品详情「确认交易」→ 卡片=已接受（出现「开始交易」）
#   → 卖家「开始交易」→ 卡片=交易中（出现「确认完成」）
#   → 买家「确认完成」→ 卡片=已完成；库中 trade=COMPLETED、product=SOLD
#
# 说明（本机实测约定）：
# - agent-browser 走 node 入口调用（npm 全局 shim 在本机 PATH 上不稳）；
# - **所有传给 node / python 的路径必须是 Windows 风格**（C:/...）：
#   Git Bash 的 /c/... 会被 Windows 端程序当成不存在的路径（本脚本用 cygpath -m 转换）；
# - 点击用 eval + element.click()：CLI 的 :has-text 选择器在本版本不生效，
#   且 Vue 组件事件用真实 DOM click 更可靠；
# - 整个流程必须在**同一个 shell** 里跑完：daemon 是本次命令的子进程，
#   跨 Bash 调用会因进程组回收而断连。

set -u

# --- 0) 补齐 coreutils（cygpath 在 PortableGit 的 usr/bin 里） ---
_PORTABLE_GIT="/c/Users/spapy/.workbuddy/binaries/PortableGit/versions/1.2.0/usr/bin"
[ -d "$_PORTABLE_GIT" ] && case ":$PATH:" in *":$_PORTABLE_GIT:"*) ;; *) export PATH="$_PORTABLE_GIT:$PATH" ;; esac

SELF="${BASH_SOURCE[0]}"
SHOT_LINUX="$(cd "${SELF%/*}" && pwd)"
ROOT_LINUX="$(cd "$SHOT_LINUX/../.." && pwd)"
# Windows 风格（正斜杠），供 node / python / agent-browser 使用
SHOT="$(cygpath -m "$SHOT_LINUX" 2>/dev/null || echo "$SHOT_LINUX")"
SEED="$SHOT/seed.json"

# DB 口令（清理/断言要用）：未加载则就地 source 项目环境脚本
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

if [ ! -f "$SEED" ]; then
  echo "缺少 $SEED —— 先运行 python scripts/e2e_p11/seed.py"; exit 2
fi
read -r BUYER SELLER PPROD < <("$PY" -c "import json;d=json.load(open(r'$SEED',encoding='utf-8'));print(d['buyer']['username'],d['seller']['username'],d['product']['id'])")
if [ -z "${PPROD:-}" ]; then echo "[致命] 读不到 seed.json 中的商品 id：$SEED"; exit 2; fi
PWD_="Test@123456"
echo "买家=$BUYER 卖家=$SELLER 商品=$PPROD 基址=$BASE 截图目录=$SHOT"

click_text() { ab eval "var e=[].slice.call(document.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }
trade_status() { ab eval "(function(){var t=document.querySelector('.trade-card .el-tag');return t?t.textContent.trim():'(no-card)';})()"; }
product_status() { ab eval "(function(){var t=document.querySelector('.tag-row .el-tag');return t?t.textContent.trim():'(no-tag)';})()"; }
# 操作区文案（既有「收藏商品 / 联系卖家」+ P11 新增「发起交易」）—— 用于断言"新按钮没有挤掉旧按钮"
actions_text() { ab eval "(function(){var a=document.querySelector('.actions');return a?a.textContent.trim():'(no-actions)';})()"; }
login() {
  ab eval 'localStorage.clear();' >/dev/null
  ab open "$BASE/login" >/dev/null; sleep 2
  ab type 'input[placeholder="请输入用户名"]' "$1" >/dev/null
  ab type 'input[type="password"]' "$PWD_" >/dev/null
  click_text "登录" >/dev/null; sleep 3
  echo "  登录 $1 → $(ab eval 'location.pathname')"
}

echo "== 1) 商品详情（游客） =="; ab open "$BASE/products/$PPROD"; sleep 3; echo "  商品状态: $(product_status)"; ab screenshot "$SHOT/01-product-guest.png"
# 断言"原有主链路未被 P11 新按钮阻断"：游客在商品详情仍能看到 收藏 / 联系卖家（P6/P10 已交付的能力）
ACT="$(actions_text)"; echo "  操作区: $ACT"
contains "$ACT" "收藏商品" "游客商品详情·原有收藏按钮仍在"
contains "$ACT" "联系卖家" "游客商品详情·原有联系卖家按钮仍在"

echo "== 2) 买家登录并发起交易 =="; login "$BUYER"; ab open "$BASE/products/$PPROD"; sleep 3
click_text "发起交易"; sleep 3
echo "  卡片状态: $(trade_status)"; ab screenshot "$SHOT/02-buyer-trade-created.png"
contains "$(trade_status)" "待确认" "买家发起后卡片状态"

echo "== 3) 卖家登录，看到待确认并点击「确认交易」 =="; login "$SELLER"; ab open "$BASE/products/$PPROD"; sleep 3
echo "  卖家视角卡片状态: $(trade_status)"; ab screenshot "$SHOT/03-seller-trade-pending.png"
contains "$(trade_status)" "待确认" "卖家确认前卡片状态"
click_text "确认交易"; sleep 3
echo "  确认后卡片状态: $(trade_status)"; ab screenshot "$SHOT/04-seller-accepted.png"
contains "$(trade_status)" "已接受" "卖家确认后卡片状态"
echo "  商品状态: $(product_status)"

echo "== 4) 卖家「开始交易」 =="; click_text "开始交易"; sleep 3
echo "  开始后卡片状态: $(trade_status)"; ab screenshot "$SHOT/05-trade-trading.png"
contains "$(trade_status)" "交易中" "卖家开始后卡片状态"

echo "== 5) 买家登录并「确认完成」 =="; login "$BUYER"; ab open "$BASE/products/$PPROD"; sleep 3
click_text "确认完成"; sleep 3
echo "  完成后卡片状态: $(trade_status)"; ab screenshot "$SHOT/06-buyer-completed.png"
contains "$(trade_status)" "已完成" "买家确认完成后卡片状态"

echo "== 6) 卖家视角：商品已售出 =="; login "$SELLER"; ab open "$BASE/products/$PPROD"; sleep 3
PSTAT="$(product_status)"; echo "  商品状态: $PSTAT"
ab screenshot "$SHOT/07-product-sold.png"
contains "$PSTAT" "已售出" "交易完成后商品状态"

ab close >/dev/null 2>&1

echo "== 7) 数据库落态核对 =="
DBSTATE=$("$PY" - "$PPROD" <<'PYEOF'
import os, subprocess, sys
pid = sys.argv[1]
def q(sql):
    r = subprocess.run(["docker","exec","campus-market-mysql","mysql","-ucampus_app",
        "-p"+os.environ.get("DB_PASSWORD",""),"--default-character-set=utf8mb4","campus_market","-N","-e",sql],
        capture_output=True)
    return (r.stdout or b"").decode("utf-8","replace").strip()
print(q("SELECT CONCAT(t.status,'|',p.status) FROM trade t JOIN product p ON t.product_id=p.id WHERE p.id=%s;" % pid))
PYEOF
)
echo "  库中 (trade|product) = $DBSTATE"
check "$DBSTATE" "COMPLETED|SOLD" "交易完成态与商品售出态"

echo "===== P11 E2E 结果：$PASS 通过 / $FAIL 失败 — 截图见 $SHOT ====="
[ "$FAIL" = "0" ] && exit 0 || exit 1
