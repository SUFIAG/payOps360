@echo off
setlocal
rem ==========================================================================
rem  PayOps360 local starter: backend API (port 8417) + web console (port 3417)
rem  Double-click to start. Each server opens in its own window.
rem  Run stop_payops360.bat (or close both windows) to stop.
rem  Needs: JDK 17+, Node 20+, PostgreSQL on localhost:5432 with database payops360.
rem ==========================================================================
cd /d "%~dp0"
title PayOps360 starter

rem ---- local settings (override by setting them before running this file) ----
if not defined DB_PASSWORD set "DB_PASSWORD=postgres"
if not defined PAYOPS_ADMIN_PASSWORD set "PAYOPS_ADMIN_PASSWORD=PayOps#Admin2026"
set "SPRING_PROFILES_ACTIVE=dev"
set "PAYOPS_PORT=8417"
set "BACKEND_URL=http://localhost:8417"

echo.
echo  PayOps360 - starting local environment
echo  ---------------------------------------

rem ---- prerequisites ----
where java >nul 2>nul || (echo  [X] Java not found. Install JDK 17+ and add it to PATH. & goto :fail)
where node >nul 2>nul || (echo  [X] Node.js not found. Install Node 20+ and add it to PATH. & goto :fail)
powershell -NoProfile -Command "exit [int]!(Test-NetConnection localhost -Port 5432 -InformationLevel Quiet -WarningAction SilentlyContinue)" >nul 2>nul
if errorlevel 1 (echo  [X] PostgreSQL is not listening on localhost:5432. Start it first. & goto :fail)
echo  [ok] Java, Node and PostgreSQL found

rem ---- ports must be free ----
call :portfree 8417 || (echo  [X] Port 8417 is in use. Run stop_payops360.bat first. & goto :fail)
call :portfree 3417 || (echo  [X] Port 3417 is in use. Run stop_payops360.bat first. & goto :fail)

rem ---- frontend dependencies (first run only) ----
if not exist "frontend\node_modules\.bin\next.cmd" (
  echo  [..] Installing frontend dependencies, first run only...
  pushd frontend
  call npm install --no-fund --no-audit || (popd & echo  [X] npm install failed & goto :fail)
  popd
)

rem ---- start backend (compiles changed sources, runs migrations, seeds the demo tenant) ----
echo  [..] Starting backend API on http://localhost:8417
start "PayOps360 API (8417)" /d "%~dp0backend" cmd /k "mvnw.cmd -q spring-boot:run"

rem ---- wait until the API is healthy (up to 5 minutes; the first run downloads Maven dependencies) ----
echo  [..] Waiting for the API to become healthy...
powershell -NoProfile -Command "$d=(Get-Date).AddMinutes(5); while((Get-Date) -lt $d){ try{ if((Invoke-WebRequest -UseBasicParsing -TimeoutSec 3 http://localhost:8417/actuator/health).StatusCode -eq 200){exit 0} }catch{}; Start-Sleep 3 }; exit 1"
if errorlevel 1 (echo  [X] The API did not become healthy. Check the "PayOps360 API" window for the error. & goto :fail)
echo  [ok] API is up

rem ---- start frontend ----
echo  [..] Starting web console on http://localhost:3417
start "PayOps360 Web (3417)" /d "%~dp0frontend" cmd /k "npm run dev"
powershell -NoProfile -Command "$d=(Get-Date).AddMinutes(3); while((Get-Date) -lt $d){ try{ if((Invoke-WebRequest -UseBasicParsing -TimeoutSec 30 http://localhost:3417/login).StatusCode -eq 200){exit 0} }catch{}; Start-Sleep 3 }; exit 1"
if errorlevel 1 (echo  [!] Console is still compiling; open http://localhost:3417 in a moment.) else (echo  [ok] Console is up)

start "" http://localhost:3417
echo.
echo  PayOps360 is running:
echo    Console : http://localhost:3417
echo    API     : http://localhost:8417   (Swagger: http://localhost:8417/swagger-ui.html)
echo    Sign in : admin@payops360.io / %PAYOPS_ADMIN_PASSWORD%
echo  (The password applies when the demo tenant is first seeded; an existing database keeps its own.)
echo.
echo  To stop: run stop_payops360.bat or close the two server windows.
echo.
pause
exit /b 0

:portfree
netstat -ano | findstr /R /C:":%1 .*LISTENING" >nul && exit /b 1
exit /b 0

:fail
echo.
pause
exit /b 1
