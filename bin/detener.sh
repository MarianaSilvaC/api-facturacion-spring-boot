#!/usr/bin/env bash
# Detiene el API de facturación iniciado con bin/iniciar.sh.
#
# Uso:   bin/detener.sh
#
# Envía la señal SIGTERM para que Spring Boot se apague de forma ordenada: deja de aceptar
# solicitudes, termina las que están en curso, cierra la base de datos y registra el apagado
# en la bitácora. Si el proceso no termina a tiempo, se fuerza su cierre con SIGKILL.
set -euo pipefail

RAIZ="$(cd "$(dirname "$0")/.." && pwd)"

# En Windows (Git Bash), kill no puede apagar de forma ordenada un programa de Windows como
# java.exe, solo terminarlo de golpe. Por eso ahí se usa la versión de PowerShell del script.
case "$(uname -s)" in
    MINGW* | MSYS* | CYGWIN*)
        exec powershell.exe -NoProfile -ExecutionPolicy Bypass -File "$(cygpath -w "$RAIZ/bin/detener.ps1")"
        ;;
esac

LOG="$RAIZ/logs/facturacion.log"
ARCHIVO_PID="$RAIZ/facturacion.pid"
ESPERA_MAXIMA=40   # segundos; Spring Boot espera hasta 30 s a que terminen las solicitudes en curso

if [ ! -f "$ARCHIVO_PID" ]; then
    echo "El servicio no está en ejecución (no existe $ARCHIVO_PID)."
    exit 0
fi

PID="$(cat "$ARCHIVO_PID")"
if ! kill -0 "$PID" 2>/dev/null; then
    echo "El servicio no está en ejecución (el proceso $PID ya no existe)."
    rm -f "$ARCHIVO_PID"
    exit 0
fi

echo "Deteniendo el servicio (PID $PID)..."
kill -TERM "$PID"

for ((segundo = 0; segundo < ESPERA_MAXIMA; segundo++)); do
    if ! kill -0 "$PID" 2>/dev/null; then
        rm -f "$ARCHIVO_PID"
        echo "Servicio detenido."
        echo "Bitácora: $LOG"
        exit 0
    fi
    sleep 1
done

echo "El servicio no se detuvo en $ESPERA_MAXIMA s; se forzará el cierre."
kill -KILL "$PID" 2>/dev/null || true
rm -f "$ARCHIVO_PID"
echo "Servicio detenido de forma forzada."
