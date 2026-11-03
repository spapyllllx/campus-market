@echo off
REM ============================================================================
REM 校园闲置交易平台 - 一键启动开发环境（双击本文件即可，无需 AI 对话）
REM
REM 原理：用 Windows start 打开两个【独立命令窗口】分别运行前端(Vite)与
REM       后端(Spring Boot)。进程归你自己的 Windows 会话所有，不依赖任何
REM       AI 对话 / 终端，因此不会像"在对话里跑后台"那样被回收。
REM
REM 前置条件：Docker Desktop 已启动（campus-market-mysql 容器健康）。
REM 关闭方式：直接关掉那两个窗口即可。
REM 冲突处理：若提示端口被占用，说明已有旧窗口在跑，先关掉旧窗口再双击本脚本。
REM ============================================================================

set "BASH=E:\WorkBuddyData\binaries\PortableGit\versions\1.2.0\usr\bin\bash.exe"

echo [start-dev] 正在启动校园闲置交易平台开发环境...

REM --- 前端：npm 已在系统 PATH，直接开独立窗口（默认 5173） ---
start "campus-market 前端 (5173)" cmd /k "cd /d E:\projects\campus-market\frontend && npm run dev"

REM --- 后端：用 Git Bash 加载 dev-env.sh（JDK17 / Maven / docker/.env 口令），默认 8081 ---
start "campus-market 后端 (8081)" "%BASH%" -c "cd /e/projects/campus-market && source scripts/dev-env.sh && cd backend && mvn spring-boot:run; exec bash"

echo [start-dev] 已启动两个窗口。
echo [start-dev]   前端约 5 秒后访问 http://localhost:5173/
echo [start-dev]   后端约 60 秒后就绪（看窗口出现 Started CampusMarketApplication）。
echo [start-dev] 关闭请直接关掉这两个窗口。
