@echo off
setlocal
where.exe py.exe >nul 2>nul
if not errorlevel 1 (
  py.exe -3 -X utf8 "%~dp0player_import.py"
) else (
  python.exe -X utf8 "%~dp0player_import.py"
)
set "rc=%errorlevel%"
if not "%rc%"=="0" echo Requires Python 3.10+ and curl. See README for help.
pause
exit /b %rc%
