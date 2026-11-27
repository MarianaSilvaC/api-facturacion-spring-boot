@echo off
rem Inicia el API de facturacion en Windows. Uso: bin\iniciar.cmd [puerto]
rem Ejecuta iniciar.ps1 sin depender de la politica de ejecucion de scripts de PowerShell.
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0iniciar.ps1" %*
exit /b %ERRORLEVEL%
