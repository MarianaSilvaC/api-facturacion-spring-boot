#!/usr/bin/env bash
# Inicia el API de facturación en segundo plano y guarda su bitácora en logs/facturacion.log.
#
# Uso:   bin/iniciar.sh [puerto]          (puerto por omisión: 8080)
#
# Variables de entorno opcionales:
#   JAVA_HOME        JDK que se usará (si no se define, se usa el comando java del PATH).
#   JAVA_OPTS        Opciones para la JVM, por ejemplo "-Xms256m -Xmx512m".
#   JWT_SERVICE_KEY  Llave para firmar los tokens JWT (obligatoria en producción).
#   APP_JAR          Ruta del jar, si no está en target/.
set -euo pipefail

RAIZ="$(cd "$(dirname "$0")/.." && pwd)"

# En Windows (Git Bash), kill no puede apagar de forma ordenada un programa de Windows como
# java.exe, solo terminarlo de golpe. Por eso ahí se usa la versión de PowerShell del script.
case "$(uname -s)" in
    MINGW* | MSYS* | CYGWIN*)
        exec powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$(cygpath -w "$RAIZ/bin/iniciar.ps1")" "$@"
        ;;
esac

JAR="${APP_JAR:-$RAIZ/target/facturacion-0.0.1-SNAPSHOT.jar}"
PUERTO="${1:-${PUERTO:-8080}}"
DIR_LOGS="$RAIZ/logs"
LOG="$DIR_LOGS/facturacion.log"
ARCHIVO_PID="$RAIZ/facturacion.pid"
ESPERA_MAXIMA=60          # segundos que se espera a que Spring Boot termine de arrancar
BITACORAS_ANTERIORES=10   # bitácoras de ejecuciones anteriores que se conservan

if [ -n "${JAVA_HOME:-}" ]; then
    JAVA="$JAVA_HOME/bin/java"
else
    JAVA="java"
fi

# Evita iniciar una segunda instancia.
if [ -f "$ARCHIVO_PID" ] && kill -0 "$(cat "$ARCHIVO_PID")" 2>/dev/null; then
    echo "El servicio ya está en ejecución (PID $(cat "$ARCHIVO_PID"))."
    exit 1
fi
rm -f "$ARCHIVO_PID"

if [ ! -f "$JAR" ]; then
    echo "No se encontró el archivo $JAR"
    echo "Genera el jar con: mvn clean package"
    exit 1
fi

if [ -z "${JWT_SERVICE_KEY:-}" ]; then
    echo "Aviso: JWT_SERVICE_KEY no está definida; se usará la llave de desarrollo."
fi

# Conserva la bitácora de la ejecución anterior, con la fecha y la hora en el nombre,
# y elimina las más antiguas para que la carpeta logs no crezca sin límite.
mkdir -p "$DIR_LOGS"
if [ -s "$LOG" ]; then
    mv "$LOG" "$DIR_LOGS/facturacion-$(date +%Y%m%d-%H%M%S).log"
fi
ls -1t "$DIR_LOGS"/facturacion-2*.log 2>/dev/null | tail -n +$((BITACORAS_ANTERIORES + 1)) \
    | while read -r bitacora; do rm -f "$bitacora"; done || true

echo "Iniciando el servicio en el puerto $PUERTO..."
# nohup mantiene el proceso vivo al cerrar la terminal; la salida estándar y la de errores
# se envían a la bitácora.
# shellcheck disable=SC2086  # JAVA_OPTS puede contener varias opciones separadas por espacios
nohup "$JAVA" ${JAVA_OPTS:-} -jar "$JAR" --server.port="$PUERTO" > "$LOG" 2>&1 &
PID=$!
echo "$PID" > "$ARCHIVO_PID"

# Espera a que Spring Boot termine de arrancar o a que el proceso falle.
for ((segundo = 0; segundo < ESPERA_MAXIMA; segundo++)); do
    if grep -q "Started FacturacionApplication" "$LOG"; then
        echo "Servicio iniciado (PID $PID) en http://localhost:$PUERTO"
        echo "Bitácora: $LOG"
        exit 0
    fi
    if ! kill -0 "$PID" 2>/dev/null; then
        echo "El servicio no pudo iniciar. Últimas líneas de la bitácora:"
        tail -n 20 "$LOG"
        rm -f "$ARCHIVO_PID"
        exit 1
    fi
    sleep 1
done

echo "El servicio sigue iniciando después de $ESPERA_MAXIMA s (PID $PID). Revisa la bitácora: $LOG"
