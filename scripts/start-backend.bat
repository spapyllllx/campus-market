@echo off
REM 本文件含中文，必须切到 UTF-8 代码页，否则 cmd 按 GBK 解析会乱码
chcp 65001 >nul
REM ============================================================================
REM 校园闲置交易平台 - 仅启动【后端】（双击本文件，不开前端窗口）
REM
REM 什么时候用它：
REM   前端(Vite) 已经在 5173 跑着，只想重启后端 8081 —— 比如 AI 会话结束、
REM   对话里跑的后端被回收了，而页面还要继续演示。
REM
REM 为什么不用 start-dev.bat：
REM   那个脚本会**同时**开一个前端窗口。前端已在 5173 时，Vite 会自动改用 5174，
REM   而后端 CORS 只放行 5173 —— 页面能开、接口全炸，看起来像"后端挂了"，其实不是。
REM
REM 前置条件：Docker Desktop 已启动（campus-market-mysql 容器健康）。
REM 关闭方式：直接关掉弹出的窗口。
REM ============================================================================

REM --- 动态定位 Git Bash（与 start-dev.bat 同一套探测逻辑，写死版本号会在升级后失败）---
set "BASH="
if exist "C:\Program Files\Git\bin\bash.exe" set "BASH=C:\Program Files\Git\bin\bash.exe"
if not defined BASH if exist "E:\WorkBuddyData\binaries\PortableGit\versions\current\usr\bin\bash.exe" set "BASH=E:\WorkBuddyData\binaries\PortableGit\versions\current\usr\bin\bash.exe"
if not defined BASH for /d %%D in ("E:\WorkBuddyData\binaries\PortableGit\versions\*") do if exist "%%~fD\usr\bin\bash.exe" set "BASH=%%~fD\usr\bin\bash.exe"
if not defined BASH if exist "C:\Users\spapy\.workbuddy\binaries\PortableGit\versions\1.3.0\bin\bash.exe" set "BASH=C:\Users\spapy\.workbuddy\binaries\PortableGit\versions\1.3.0\bin\bash.exe"
if not defined BASH (
  echo [start-backend][错误] 没找到 Git Bash（bash.exe）。请手动改本文件的 BASH 变量为你的 bash.exe 绝对路径。
  pause
  exit /b 1
)

REM --- 端口占用则直接提示，不要开第二个后端（第二个必然启动失败，日志还很难看）---
netstat -ano | findstr /R /C:":8081 .*LISTENING" >nul
if not errorlevel 1 (
  echo [start-backend] 8081 已被占用 —— 后端应该已经在跑了。
  echo [start-backend] 先访问 http://localhost:8081/api/products?size=1 确认；确需重启请先关掉旧的 java 进程。
  pause
  exit /b 0
)

echo [start-backend] Git Bash = %BASH%
echo [start-backend] 正在启动后端（8081），约 60 秒就绪，看到 Started CampusMarketApplication 即可用。
start "campus-market 后端 (8081)" "%BASH%" -c "cd /e/projects/campus-market && source scripts/dev-env.sh && cd backend && mvn spring-boot:run; exec bash"
