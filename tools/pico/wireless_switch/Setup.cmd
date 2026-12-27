@echo off
setlocal
if exist "%~dp0platform-tools\adb.exe" set "PATH=%~dp0platform-tools;%PATH%"
where.exe py.exe >nul 2>nul
if not errorlevel 1 (
  py.exe -3 -X utf8 "%~dp0tools\pico\wireless_switch\setup_switch.py"
) else (
  python.exe -X utf8 "%~dp0tools\pico\wireless_switch\setup_switch.py"
)
set "rc=%errorlevel%"
pause
exit /b %rc%
