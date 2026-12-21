@echo off
REM 本文件含中文，必须切到 UTF-8 代码页，否则 cmd 按 GBK 解析会乱码
REM （2026-11-19 实测：不加这行，中文行被拆成 's-market' 之类假命令，前端窗口起不来）
chcp 65001 >nul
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

REM --- 动态定位 Git Bash（原先写死 versions\1.2.0，本机已升级到 1.3.0，双击会直接失败）---
set "BASH="
if exist "C:\Program Files\Git\bin\bash.exe" set "BASH=C:\Program Files\Git\bin\bash.exe"
if not defined BASH if exist "E:\WorkBuddyData\binaries\PortableGit\versions\current\usr\bin\bash.exe" set "BASH=E:\WorkBuddyData\binaries\PortableGit\versions\current\usr\bin\bash.exe"
if not defined BASH for /d %%D in ("E:\WorkBuddyData\binaries\PortableGit\versions\*") do if exist "%%~fD\usr\bin\bash.exe" set "BASH=%%~fD\usr\bin\bash.exe"
if not defined BASH if exist "C:\Users\spapy\.workbuddy\binaries\PortableGit\versions\1.3.0\bin\bash.exe" set "BASH=C:\Users\spapy\.workbuddy\binaries\PortableGit\versions\1.3.0\bin\bash.exe"
if not defined BASH (
  echo [start-dev][错误] 没找到 Git Bash（bash.exe）。请手动改本文件的 BASH 变量为你的 bash.exe 绝对路径。
  pause
  exit /b 1
)
echo [start-dev] Git Bash = %BASH%

echo [start-dev] 正在启动校园闲置交易平台开发环境...

REM --- 前端：npm 已在系统 PATH，直接开独立窗口（默认 5173） ---
start "campus-market 前端 (5173)" cmd /k "cd /d E:\projects\campus-market\frontend && npm run dev"

REM --- 后端：用 Git Bash 加载 dev-env.sh（JDK17 / Maven / docker/.env 口令），默认 8081 ---
start "campus-market 后端 (8081)" "%BASH%" -c "cd /e/projects/campus-market && source scripts/dev-env.sh && cd backend && mvn spring-boot:run; exec bash"

echo [start-dev] 已启动两个窗口。
echo [start-dev]   前端约 5 秒后访问 http://localhost:5173/
echo [start-dev]   后端约 60 秒后就绪（看窗口出现 Started CampusMarketApplication）。
echo [start-dev] 关闭请直接关掉这两个窗口。
