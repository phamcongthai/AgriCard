@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0scripts\Android.ps1" -Port 8443 -Secure
pause
