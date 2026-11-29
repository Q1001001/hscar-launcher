@echo off
rem HSCar Launcher installer (double-click)
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0installer\install.ps1"
