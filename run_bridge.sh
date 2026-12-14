#!/usr/bin/env bash
# Startup script for Bambu Lab X1C MQTT-to-HTTP Bridge (Git Bash / WSL / Linux)
set -e
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
cd "$SCRIPT_DIR"

if [ -f "$SCRIPT_DIR/.env" ]; then
  set -a
  # shellcheck disable=SC1091
  . "$SCRIPT_DIR/.env"
  set +a
fi

export X1C_IP="${X1C_IP:-192.168.1.100}"
export X1C_ACCESS_CODE="${X1C_ACCESS_CODE:-YOUR_ACCESS_CODE}"
export X1C_SERIAL="${X1C_SERIAL:-00M09XXXXXXXXXX}"
export BRIDGE_PORT="${BRIDGE_PORT:-8080}"

if [ -x "$SCRIPT_DIR/.venv/Scripts/python.exe" ]; then
  PY="$SCRIPT_DIR/.venv/Scripts/python.exe"
elif [ -x "$SCRIPT_DIR/.venv/bin/python" ]; then
  PY="$SCRIPT_DIR/.venv/bin/python"
else
  PY="python3"
fi

exec "$PY" -m uvicorn server:app --host 0.0.0.0 --port "$BRIDGE_PORT"
