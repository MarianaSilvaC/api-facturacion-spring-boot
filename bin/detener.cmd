@echo off
rem Detiene el API de facturacion en Windows. Uso: bin\detener.cmd
rem Ejecuta detener.ps1 sin depender de la politica de ejecucion de scripts de PowerShell.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0detener.ps1" %*
exit /b %ERRORLEVEL%
