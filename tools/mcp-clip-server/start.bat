@echo off
chcp 65001 >nul
set PYTHONIOENCODING=utf-8
py "%~dp0clip_server.py" %*
pause
