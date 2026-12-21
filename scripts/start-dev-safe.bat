@echo off
REM ===========================================================================
REM campus-market dev launcher - PURE ASCII, no Chinese chars on purpose.
REM
REM Why a separate file:
REM   start-dev.bat carries Chinese comments in UTF-8 (no BOM). When cmd runs it
REM   under an already-UTF-8 console, cmd mis-computes offsets and executes
REM   fragments of the comments as commands, e.g.:
REM       '?Windows' is not recognized as an internal or external command
REM       's-market' is not recognized ...
REM   Keeping this file ASCII-only removes the whole class of problems.
REM
REM What it does: opens two independent console windows (backend 8081,
REM frontend 5173). They belong to your Windows session, so closing any AI
REM chat does NOT kill them.
REM
REM Prereq: Docker Desktop running (container campus-market-mysql healthy).
REM Close: just close the two windows.
REM ===========================================================================
setlocal

REM --- locate git bash (same probe chain as start-dev.bat) ---
set "BASH="
if exist "C:\Program Files\Git\bin\bash.exe" set "BASH=C:\Program Files\Git\bin\bash.exe"
if not defined BASH if exist "E:\WorkBuddyData\binaries\PortableGit\versions\current\usr\bin\bash.exe" set "BASH=E:\WorkBuddyData\binaries\PortableGit\versions\current\usr\bin\bash.exe"
if not defined BASH for /d %%D in ("E:\WorkBuddyData\binaries\PortableGit\versions\*") do if exist "%%~fD\usr\bin\bash.exe" set "BASH=%%~fD\usr\bin\bash.exe"
if not defined BASH if exist "C:\Users\spapy\.workbuddy\binaries\PortableGit\versions\1.3.0\bin\bash.exe" set "BASH=C:\Users\spapy\.workbuddy\binaries\PortableGit\versions\1.3.0\bin\bash.exe"
if not defined BASH (
  echo [ERROR] bash.exe not found. Edit the BASH variable in this file.
  pause
  exit /b 1
)

REM --- JDK 17 absolute path: PATH java on this machine is 1.8 and Spring Boot 3 needs 17+ ---
set "JAVA17=C:\Program Files\Java\jdk-17\bin\java.exe"
set "JAR=E:\projects\campus-market\backend\target\campus-market-backend-0.0.1-SNAPSHOT.jar"

REM --- refuse to start a second backend on 8081 ---
netstat -ano | findstr /R /C:":8081 .*LISTENING" >nul
if not errorlevel 1 (
  echo [start-dev-safe] 8081 already listening - backend is probably running.
  echo [start-dev-safe] Check http://localhost:8081/api/products?size=1 first.
) else (
  if exist "%JAR%" (
    echo [start-dev-safe] starting backend from jar...
    start "campus-market backend 8081" "%BASH%" -c "cd /e/projects/campus-market && source scripts/dev-env.sh && '/c/Program Files/Java/jdk-17/bin/java.exe' -jar '$JAR'; exec bash"
  ) else (
    echo [start-dev-safe] jar not found, falling back to mvn spring-boot:run...
    start "campus-market backend 8081" "%BASH%" -c "cd /e/projects/campus-market && source scripts/dev-env.sh && cd backend && mvn spring-boot:run; exec bash"
  )
)

REM --- frontend ---
netstat -ano | findstr /R /C:":5173 .*LISTENING" >nul
if not errorlevel 1 (
  echo [start-dev-safe] 5173 already listening - frontend is probably running.
) else (
  echo [start-dev-safe] starting frontend...
  start "campus-market frontend 5173" cmd /k "cd /d E:\projects\campus-market\frontend && npm run dev"
)

echo.
echo [start-dev-safe] backend 8081  -> about 20s to be ready
echo [start-dev-safe] frontend 5173 -> about 5s
echo [start-dev-safe] local : http://localhost:5173/
echo [start-dev-safe] LAN   : http://%COMPUTERNAME%:5173/  (use this from phone/same wifi)
echo [start-dev-safe] close the two windows to stop.
echo.
pause
