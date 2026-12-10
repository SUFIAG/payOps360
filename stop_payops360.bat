@echo off
rem Stops the PayOps360 local servers (API on 8417, console on 3417).
for %%P in (8417 3417) do (
  for /f "tokens=5" %%I in ('netstat -ano ^| findstr /R /C:":%%P .*LISTENING"') do (
    taskkill /PID %%I /T /F >nul 2>nul && echo Stopped process %%I on port %%P
  )
)
echo PayOps360 stopped.
timeout /t 3 >nul
