<#
    Detiene el API de facturación iniciado con bin\iniciar.cmd.

    Uso:   bin\detener.cmd

    Windows no tiene la señal SIGTERM de Linux. El equivalente para una aplicación de consola
    es Ctrl+C: la JVM lo recibe y Spring Boot se apaga de forma ordenada (deja de aceptar
    solicitudes, termina las que están en curso, cierra la base de datos y registra el apagado
    en la bitácora). Si el proceso no termina a tiempo, se fuerza su cierre.
#>
$ErrorActionPreference = 'Stop'

# Si la salida va a otro programa (por ejemplo, Git Bash), se envía en UTF-8 para conservar los acentos.
if ([Console]::IsOutputRedirected) {
    try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false } catch { }
}

$raiz = Split-Path -Parent $PSScriptRoot
$log = Join-Path $raiz 'logs\facturacion.log'
$archivoPid = Join-Path $raiz 'facturacion.pid'
$esperaMaxima = 40   # segundos; Spring Boot espera hasta 30 s a que terminen las solicitudes en curso

if (-not (Test-Path $archivoPid)) {
    Write-Host "El servicio no está en ejecución (no existe $archivoPid)."
    exit 0
}

$idServicio = [int] (Get-Content $archivoPid -Raw)
$proceso = Get-Process -Id $idServicio -ErrorAction SilentlyContinue
if (-not $proceso) {
    Write-Host "El servicio no está en ejecución (el proceso $idServicio ya no existe)."
    Remove-Item $archivoPid
    exit 0
}

Write-Host "Deteniendo el servicio (PID $idServicio)..."

# Para enviar Ctrl+C hay que conectarse a la consola oculta del servicio, lo que obliga a
# desconectarse de la consola propia. Por eso lo hace un proceso auxiliar de PowerShell.
$enviarCtrlC = @"
Add-Type -Namespace Win32 -Name Consola -MemberDefinition '
    [DllImport("kernel32.dll")] public static extern bool FreeConsole();
    [DllImport("kernel32.dll")] public static extern bool AttachConsole(uint idProceso);
    [DllImport("kernel32.dll")] public static extern bool SetConsoleCtrlHandler(System.IntPtr manejador, bool agregar);
    [DllImport("kernel32.dll")] public static extern bool GenerateConsoleCtrlEvent(uint evento, uint grupo);
'
[Win32.Consola]::FreeConsole() | Out-Null
if (-not [Win32.Consola]::AttachConsole($idServicio)) { exit 1 }
# El proceso auxiliar ignora el Ctrl+C que él mismo envía a la consola.
[Win32.Consola]::SetConsoleCtrlHandler([System.IntPtr]::Zero, `$true) | Out-Null
if (-not [Win32.Consola]::GenerateConsoleCtrlEvent(0, 0)) { exit 1 }
exit 0
"@
$comandoCodificado = [Convert]::ToBase64String([Text.Encoding]::Unicode.GetBytes($enviarCtrlC))
$auxiliar = Start-Process powershell.exe -ArgumentList '-NoProfile', '-NonInteractive', '-EncodedCommand', $comandoCodificado `
    -WindowStyle Hidden -Wait -PassThru

if ($auxiliar.ExitCode -eq 0 -and $proceso.WaitForExit($esperaMaxima * 1000)) {
    Remove-Item $archivoPid
    Write-Host 'Servicio detenido.'
    Write-Host "Bitácora: $log"
    exit 0
}

Write-Host 'El servicio no se detuvo de forma ordenada; se forzará el cierre.'
Stop-Process -Id $idServicio -Force
$proceso.WaitForExit(5000) | Out-Null
Remove-Item $archivoPid
try {
    Add-Content -Path $log -Encoding utf8 `
        -Value "$(Get-Date -Format 'yyyy-MM-ddTHH:mm:ss') detener.ps1: el servicio (PID $idServicio) se detuvo de forma forzada."
} catch {
    Write-Host "No se pudo registrar el cierre forzado en la bitácora: $($_.Exception.Message)"
}
Write-Host 'Servicio detenido de forma forzada.'
