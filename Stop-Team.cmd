@echo off
call "%~dp0Team.cmd" stop
set "result=%ERRORLEVEL%"
pause
exit /b %result%
