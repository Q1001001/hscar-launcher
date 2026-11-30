@echo off
rem HSCar Launcher uninstaller (double-click)
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0installer\install.ps1" uninstall
