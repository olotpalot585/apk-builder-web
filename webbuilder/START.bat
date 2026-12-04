@echo off
start "" powershell -NoProfile -ExecutionPolicy Bypass -WindowStyle Hidden -File "%~dp0start-server.ps1"
timeout /t 8 /nobreak >nul
start "" http://localhost:4567/
