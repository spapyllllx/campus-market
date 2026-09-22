#!/usr/bin/env bash
# P10 平台内沟通 —— 浏览器 E2E 驱动脚本（scripts/e2e_p10/run_e2e.sh）。
#
# 前置：
#   1) 后端在 8081 运行：cd backend && source ../scripts/dev-env.sh && mvn spring-boot:run
#   2) 前端在 5173 运行：cd frontend && npm run dev   （**必须 5173**：
#      后端 CORS 只放行 http://localhost:5173 / http://127.0.0.1:5173，
#      见 backend/.../config/SecurityConfig.java#corsConfigurationSource；
#      换个端口会得到 "Invalid CORS request" 403，登录都过不去）
#   3) 已播种数据：python scripts/e2e_p10/seed.py
#
# 运行：bash scripts/e2e_p10/run_e2e.sh
# 产物：同目录 01~09 截图；跑完可用 python scripts/e2e_p10/cleanup.py 清理测试数据。
#
# 说明（本机实测约定）：
# - agent-browser 走 node 入口调用（npm 全局 shim 在本机 PATH 上不稳）；
# - 点击用 eval + element.click()：CLI 的 :has-text 选择器在本版本不生效，
#   且 Vue 组件事件用真实 DOM click 更可靠；
# - 整个流程必须在**同一个 shell** 里跑完：daemon 是本次命令的子进程，
#   跨 Bash 调用会因进程组回收而断连。

set -u

SELF="${BASH_SOURCE[0]}"
SHOT="$(cd "${SELF%/*}" && pwd)"
ROOT="$(cd "$SHOT/../.." && pwd)"
SEED="$SHOT/seed.json"

BASE="${E2E_BASE:-http://localhost:5173}"
NODE_BIN="${NODE_BIN:-C:/Users/spapy/.workbuddy/binaries/node/versions/22.22.2-3}"
AB_JS="${AB_JS:-C:/Users/spapy/.workbuddy/binaries/node/agent-browser-global/node_modules/agent-browser/bin/agent-browser.js}"
PY="${PY:-C:/Users/spapy/.workbuddy/binaries/python/versions/3.13.12/python.exe}"

export PATH="$NODE_BIN:$PATH"
unset HTTP_PROXY HTTPS_PROXY http_proxy https_proxy

ab() { node "$AB_JS" "$@" || true; }

if [ ! -f "$SEED" ]; then
  echo "缺少 $SEED —— 先运行 python scripts/e2e_p10/seed.py"; exit 2
fi
read -r BUYER SELLER PPROD < <("$PY" -c "import json;d=json.load(open(r'$SEED',encoding='utf-8'));print(d['buyer']['username'],d['seller']['username'],d['product']['id'])")
PWD_="Test@123456"
echo "买家=$BUYER 卖家=$SELLER 商品=$PPROD 基址=$BASE"

click_text() { ab eval "var e=[].slice.call(document.querySelectorAll('button')).find(function(x){return x.textContent.indexOf('$1')>-1}); if(e)e.click();"; }

echo "== 1) 商品详情（游客） =="; ab open "$BASE/products/$PPROD"; sleep 3; ab screenshot "$SHOT/01-product.png"
echo "== 2) 点「联系卖家」（游客）→ 跳登录 =="; click_text "联系卖家"; sleep 2; echo "url=$(ab eval 'location.href')"
echo "== 3) 买家登录 =="; ab type 'input[placeholder="请输入用户名"]' "$BUYER"; ab type 'input[type="password"]' "$PWD_"; ab screenshot "$SHOT/03-login-filled.png"; click_text "登录"; sleep 3; echo "url=$(ab eval 'location.href')"
echo "== 4) 点「联系卖家」（已登录）→ 进入聊天页 =="; click_text "联系卖家"; sleep 3; echo "url=$(ab eval 'location.href')"; ab screenshot "$SHOT/05-chat.png"
echo "== 5) 买家发消息 =="; ab type 'textarea' 'E2E买家：请问这台自行车还在吗？'; sleep 1; click_text "发送"; sleep 2; echo "bubbles=$(ab eval 'document.querySelectorAll(".bubble").length')"; ab screenshot "$SHOT/06-chat-sent.png"
echo "== 6) 切到卖家 =="; ab eval 'localStorage.clear();'; sleep 1; ab open "$BASE/login"; sleep 2; ab type 'input[placeholder="请输入用户名"]' "$SELLER"; ab type 'input[type="password"]' "$PWD_"; click_text "登录"; sleep 3; echo "url=$(ab eval 'location.href')"
echo "== 7) 卖家「我的消息」= 未读 =="; ab open "$BASE/conversations"; sleep 3; ab screenshot "$SHOT/07-conversations-unread.png"
echo "== 8) 打开会话，看到买家消息 =="; ab eval 'var c=document.querySelector(".conv-item"); if(c)c.click();'; sleep 3; echo "url=$(ab eval 'location.href')"; ab screenshot "$SHOT/08-seller-chat.png"
echo "== 9) 卖家回复 =="; ab type 'textarea' 'E2E卖家：还在的，东门食堂见面看货吧'; sleep 1; click_text "发送"; sleep 2; echo "bubbles=$(ab eval 'document.querySelectorAll(".bubble").length')"; ab screenshot "$SHOT/09-seller-reply.png"

ab close >/dev/null 2>&1
echo "E2E 完成，截图见 $SHOT"
