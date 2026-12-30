@echo off
rem Owner: GHOST-NOTE (created 2026-12-30)
rem Double-click this. It runs install.ps1, which does the work.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install.ps1" %*
pause
