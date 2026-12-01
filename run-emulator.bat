@echo off
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0tools\run_emulator.ps1" %*
