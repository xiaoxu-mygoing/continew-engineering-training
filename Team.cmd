@echo off
setlocal
chcp 65001 >nul
cd /d "%~dp0" || exit /b 1
py -3 -X utf8 -u deploy\windows\team.py %*
set "result=%ERRORLEVEL%"
if "%~1"=="" pause
exit /b %result%
