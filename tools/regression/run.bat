@echo off
setlocal
cd /d "%~dp0\..\.."
py -3 -B tools\regression\regression.py %*
set "result=%errorlevel%"
echo.
echo Regression exited with code %result%.
exit /b %result%
