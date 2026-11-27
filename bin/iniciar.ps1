<#
    Inicia el API de facturación en segundo plano y guarda su bitácora en logs\facturacion.log.

    Uso:   bin\iniciar.cmd [puerto]          (puerto por omisión: 8080)

    Variables de entorno opcionales:
      JAVA_HOME        JDK que se usará (si no se define, se usa el comando java del PATH).
      JAVA_OPTS        Opciones para la JVM, por ejemplo "-Xms256m -Xmx512m".
      JWT_SERVICE_KEY  Llave para firmar los tokens JWT (obligatoria en producción).
      APP_JAR          Ruta del jar, si no está en target\.
#>
param(
    [int] $Puerto = $(if ($env:PUERTO) { [int] $env:PUERTO } else { 8080 })
)

$ErrorActionPreference = 'Stop'

# Si la salida va a otro programa (por ejemplo, Git Bash), se envía en UTF-8 para conservar los acentos.
if ([Console]::IsOutputRedirected) {
    try { [Console]::OutputEncoding = New-Object System.Text.UTF8Encoding $false } catch { }
}

$raiz = Split-Path -Parent $PSScriptRoot
$jar = if ($env:APP_JAR) { $env:APP_JAR } else { Join-Path $raiz 'target\facturacion-0.0.1-SNAPSHOT.jar' }
$dirLogs = Join-Path $raiz 'logs'
$log = Join-Path $dirLogs 'facturacion.log'
$archivoPid = Join-Path $raiz 'facturacion.pid'
$esperaMaxima = 60          # segundos que se espera a que Spring Boot termine de arrancar
$bitacorasAnteriores = 10   # bitácoras de ejecuciones anteriores que se conservan
$java = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\java.exe' } else { 'java.exe' }

# Evita iniciar una segunda instancia.
if (Test-Path $archivoPid) {
    $pidAnterior = [int] (Get-Content $archivoPid -Raw)
    if (Get-Process -Id $pidAnterior -ErrorAction SilentlyContinue) {
        Write-Host "El servicio ya está en ejecución (PID $pidAnterior)."
        exit 1
    }
    Remove-Item $archivoPid
}

if (-not (Test-Path $jar)) {
    Write-Host "No se encontró el archivo $jar"
    Write-Host 'Genera el jar con: mvn clean package'
    exit 1
}

if (-not $env:JWT_SERVICE_KEY) {
    Write-Host 'Aviso: JWT_SERVICE_KEY no está definida; se usará la llave de desarrollo.'
}

# Conserva la bitácora de la ejecución anterior, con la fecha y la hora en el nombre,
# y elimina las más antiguas para que la carpeta logs no crezca sin límite.
New-Item -ItemType Directory -Force $dirLogs | Out-Null
if ((Test-Path $log) -and (Get-Item $log).Length -gt 0) {
    $sello = Get-Date -Format 'yyyyMMdd-HHmmss'
    Move-Item $log (Join-Path $dirLogs "facturacion-$sello.log")
}
Get-ChildItem $dirLogs -Filter 'facturacion-2*.log' | Sort-Object LastWriteTime -Descending |
    Select-Object -Skip $bitacorasAnteriores | Remove-Item

# Algunos programas inician sus procesos con la orden de ignorar Ctrl+C, y esa orden se hereda.
# Se restablece para que Java sí lo reciba y bin\detener.cmd pueda apagarlo de forma ordenada.
Add-Type -Namespace Win32 -Name Proceso -MemberDefinition '
    [DllImport("kernel32.dll")] public static extern bool SetConsoleCtrlHandler(System.IntPtr manejador, bool agregar);
'
[Win32.Proceso]::SetConsoleCtrlHandler([System.IntPtr]::Zero, $false) | Out-Null

# La salida de Java se escribe en UTF-8 para que los acentos se vean bien en la bitácora.
$opcionesJava = @('-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8')
if ($env:JAVA_OPTS) {
    $opcionesJava += $env:JAVA_OPTS -split '\s+' | Where-Object { $_ }
}
# cmd.exe agrega al final de la bitácora (>>) tanto la salida estándar como la de errores (2>&1).
# Las rutas van entre comillas porque pueden tener espacios.
$comandoJava = "`"$java`" $($opcionesJava -join ' ') -jar `"$jar`" --server.port=$Puerto >> `"$log`" 2>&1"

Write-Host "Iniciando el servicio en el puerto $Puerto..."
# Start-Process abre cmd.exe en una consola nueva y oculta, sin heredarle los manejadores de
# esta terminal: el servicio sigue en ejecución aunque se cierre, y bin\detener.cmd puede
# enviarle Ctrl+C a esa consola para apagarlo de forma ordenada.
$consola = Start-Process -FilePath 'cmd.exe' -ArgumentList "/d /s /c `"$comandoJava`"" `
    -WorkingDirectory $raiz -WindowStyle Hidden -PassThru

# El PID que se guarda es el de Java, que es el proceso hijo de cmd.exe.
$idJava = $null
for ($intento = 0; $intento -lt 40 -and -not $idJava -and -not $consola.HasExited; $intento++) {
    Start-Sleep -Milliseconds 250
    $idJava = (Get-CimInstance Win32_Process -Filter "ParentProcessId=$($consola.Id) AND Name='java.exe'").ProcessId
}

# Espera a que Spring Boot termine de arrancar o a que el proceso falle.
for ($segundo = 0; $idJava -and $segundo -lt $esperaMaxima; $segundo++) {
    if (-not (Test-Path $archivoPid)) {
        Set-Content -Path $archivoPid -Value $idJava -Encoding ascii
    }
    if (Select-String -Path $log -Pattern 'Started FacturacionApplication' -Quiet) {
        Write-Host "Servicio iniciado (PID $idJava) en http://localhost:$Puerto"
        Write-Host "Bitácora: $log"
        exit 0
    }
    if (-not (Get-Process -Id $idJava -ErrorAction SilentlyContinue)) {
        break
    }
    Start-Sleep -Seconds 1
}

if ($idJava -and (Get-Process -Id $idJava -ErrorAction SilentlyContinue)) {
    Write-Host "El servicio sigue iniciando después de $esperaMaxima s (PID $idJava). Revisa la bitácora: $log"
    exit 0
}

Write-Host 'El servicio no pudo iniciar. Últimas líneas de la bitácora:'
if (Test-Path $log) { Get-Content $log -Tail 20 }
if (Test-Path $archivoPid) { Remove-Item $archivoPid }
exit 1
