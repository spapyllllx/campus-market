#!/usr/bin/env bash
# ============================================================================
# 校园闲置交易平台 - 本机开发环境初始化脚本
#
# 用途：source 本脚本后，即可在当前 Git Bash 会话中获得可用的 git / mvn / node / pnpm。
#
# 为什么需要它（本机实测踩坑）：
#   1. Git Bash 的默认 PATH 里缺少 coreutils（grep/sed/dirname/mktemp 全部 command not found），
#      导致各类 shell 脚本（含 mvn）静默失败。
#   2. PATH 里默认的 java 是 1.8，而 Spring Boot 3.x 要求 Java 17+，必须显式切到 JDK 17。
#   3. Maven 没有独立安装，只能用 IDEA 内置的 maven3；但它的 mvn 启动脚本在含空格的
#      目录下会被 Git Bash 路径转换破坏，报 ClassNotFoundException: classworlds.launcher。
#      → 这里绕开脚本，直接用 java 调用 plexus-classworlds 启动器。
#
# 用法：
#   source scripts/dev-env.sh            # 加载环境
#   cd backend && mvn spring-boot:run    # 启动后端
# ============================================================================

# --- 0. 项目根自证（防"跑串"屏障 · 2026-09-23 新增）---
# 背景：本机同时有多个项目（campus-market / tutor 等）与多个 WorkBuddy 会话。
# WorkBuddy 会话的默认 cwd 是会话工作区目录，不会自动指向项目根；一旦会话跑串，
# mvn / 脚本就会在错误的项目树上执行。因此：source 本脚本时，当前目录必须在本仓库内，
# 否则立即报错退出（source 场景 return，直接执行场景 exit）。
#
# 实现注意（本机实测坑）：
#   1. 路径归一化用 cygpath -m 后做【不区分大小写】比较 —— 本机 PATH 里的 git 可能是
#      D 盘安装版，`git rev-parse --show-toplevel` 返回 "E:/projects/..."（Windows 风格），
#      而 pwd 给出 "/e/projects/..."（POSIX 风格），直接字符串比较永远不等。
#   2. git 探测只做【可选】的加强校验（防脚本被复制到别处运行）：git 不可用时跳过，
#      不让屏障本身失效。
_DEV_ENV_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
_DEV_ENV_ROOT_M="$(cygpath -m "$_DEV_ENV_ROOT" 2>/dev/null || echo "$_DEV_ENV_ROOT")"
_DEV_ENV_PWD_M="$(cygpath -m "$PWD" 2>/dev/null || echo "$PWD")"
case "${_DEV_ENV_PWD_M,,}" in
  "${_DEV_ENV_ROOT_M,,}"|"${_DEV_ENV_ROOT_M,,}"/*) ;;   # 在仓库内，放行
  *)
    echo "[dev-env] ✗ 致命：当前目录 $PWD 不在 campus-market 仓库（$_DEV_ENV_ROOT）内。"
    echo "[dev-env]   请先 cd 到项目根或其子目录再 source，避免把命令跑进别的项目。"
    unset _DEV_ENV_ROOT _DEV_ENV_ROOT_M _DEV_ENV_PWD_M
    return 1 2>/dev/null || exit 1
    ;;
esac
_devenv_git_top="$(git -C "$_DEV_ENV_ROOT" rev-parse --show-toplevel 2>/dev/null)"
if [ -n "$_devenv_git_top" ]; then
  _devenv_git_top="$(cygpath -m "$_devenv_git_top" 2>/dev/null || echo "$_devenv_git_top")"
  if [ "${_devenv_git_top,,}" != "${_DEV_ENV_ROOT_M,,}" ]; then
    echo "[dev-env] ✗ 致命：本脚本被复制到了仓库外运行（脚本在 $_DEV_ENV_ROOT，git toplevel=$_devenv_git_top），中止。"
    unset _DEV_ENV_ROOT _DEV_ENV_ROOT_M _DEV_ENV_PWD_M _devenv_git_top
    return 1 2>/dev/null || exit 1
  fi
fi
unset _devenv_git_top

# --- 1. 补齐 coreutils ---
_PORTABLE_GIT="/c/Users/spapy/.workbuddy/binaries/PortableGit/versions/1.2.0/usr/bin"
if [ -d "$_PORTABLE_GIT" ]; then
  case ":$PATH:" in
    *":$_PORTABLE_GIT:"*) ;;                    # 已在 PATH 中，不重复添加
    *) export PATH="$_PORTABLE_GIT:$PATH" ;;
  esac
fi

# --- 2. 切换到 JDK 17（Spring Boot 3.x 要求） ---
export JAVA_HOME="C:\\Program Files\\Java\\jdk-17"
export PATH="C:\\Program Files\\Java\\jdk-17\\bin:$PATH"

# --- 2.1 清除会污染 Spring Boot 配置的环境变量 ---
# 本机的 Agent 终端注入了 SERVER__PORT=9983（那是 WorkBuddy 自身服务在用的端口）。
# Spring Boot 的属性优先级：命令行参数 > Java 系统属性 > 【操作系统环境变量】> application.yml
# 环境变量排在 application.yml 之前，因此 SERVER__PORT 会静默吃掉 yml 里的 server.port，
# 导致后端试图占用 9983 而报 "Port 9983 was already in use"。
# 注意：本项目的 server.port 一律以 backend/src/main/resources/application.yml 为准。
unset SERVER__PORT
unset server__port

# --- 3. Maven：使用 IDEA 内置 maven3 ---
export MVN_HOME="C:\\Program Files\\JetBrains\\IntelliJ IDEA 2025.3.4\\plugins\\maven\\lib\\maven3"

mvn() {
  # multiModuleProjectDirectory 必须是 Windows 原生路径
  local _dir
  _dir="$(cygpath -w "$PWD")"
  "C:\\Program Files\\Java\\jdk-17\\bin\\java.exe" \
    -cp "$MVN_HOME\\boot\\plexus-classworlds-2.9.0.jar" \
    "-Dclassworlds.conf=$MVN_HOME\\bin\\m2.conf" \
    "-Dmaven.home=$MVN_HOME" \
    "-Dmaven.multiModuleProjectDirectory=$_dir" \
    org.codehaus.plexus.classworlds.launcher.Launcher "$@"
}
export -f mvn

# --- 4. MySQL 客户端（本机 MySQL Server 8.0，端口 3306） ---
MYSQL_BIN="C:\\Program Files\\MySQL\\MySQL Server 8.0\\bin"
if [ -d "$MYSQL_BIN" ]; then
  case ":$PATH:" in
    *":$MYSQL_BIN:"*) ;;
    *) export PATH="$MYSQL_BIN:$PATH" ;;
  esac
fi

# --- 5. 加载本机私有配置（数据库口令等，不入库） ---
# 口令原先硬编码在 docker/docker-compose.yml 与 application.yml 里，会随代码入库。
# 现在统一收到 docker/.env（已被 .gitignore 忽略），由本脚本自动加载并 export，
# 因此"source scripts/dev-env.sh 之后再启动"这个既有流程完全不变。
#
# 注意两个坑：
#   1. 用 sed 去掉行尾 \r —— .env 若被 Windows 记事本等工具存成 CRLF，
#      口令会变成 "<口令>\r"，MySQL 报的还是普通的 Access denied，
#      极难联想到是换行符问题。
#   2. 用 process substitution 而不是 .  "$file"，就是为了让上面的清洗生效。
_DEV_ENV_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEV_ENV_FILE="$_DEV_ENV_ROOT/docker/.env"
if [ -f "$DEV_ENV_FILE" ]; then
  set -a
  # shellcheck disable=SC1090
  . <(sed 's/\r$//' "$DEV_ENV_FILE")
  set +a
  _DEV_ENV_LOADED="yes"
else
  _DEV_ENV_LOADED="no (缺失: docker/.env)"
  echo "[dev-env] ⚠️  未找到 docker/.env，数据库口令等本机配置未加载。"
  echo "[dev-env] ⚠️  请先执行：cp docker/.env.example docker/.env  并填写真实口令。"
fi
unset _DEV_ENV_ROOT

echo "[dev-env] JAVA_HOME=$JAVA_HOME"
echo "[dev-env] java: $(java -version 2>&1 | head -1)"
echo "[dev-env] mvn : $(mvn -v 2>&1 | head -1)"
echo "[dev-env] pnpm: $(pnpm -v 2>&1 | head -1)"
echo "[dev-env] docker/.env: $_DEV_ENV_LOADED"
echo "[dev-env] DB_USERNAME=${DB_USERNAME:-<未设置>}  DB_PASSWORD=${DB_PASSWORD:+<已设置>}"
