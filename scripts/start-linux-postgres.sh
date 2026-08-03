#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME="${ROOT}/.runtime"
ENV_FILE="${SAFEOPS_ENV_FILE:-${ROOT}/config/safeops-postgres.env}"
BACKEND_PORT="${BACKEND_PORT:-8088}"
CONSOLE_PORT="${CONSOLE_PORT:-15175}"
POSTGRES_HOST="${SAFEOPS_POSTGRES_HOST:-127.0.0.1}"
POSTGRES_PORT="${SAFEOPS_POSTGRES_PORT:-5432}"
POSTGRES_DATABASE="${SAFEOPS_POSTGRES_DATABASE:-safeops}"
POSTGRES_USER="${SAFEOPS_POSTGRES_USER:-safeops}"
JAR="$(find "${ROOT}/app" -maxdepth 1 -type f -name '*.jar' | head -n 1)"

fail() { echo "[safeops-postgres] $*" >&2; exit 1; }

stop_runtime() {
  bash "${ROOT}/scripts/stop-linux-postgres.sh"
}

require_available_port() {
  local port="$1"
  python3 - "${port}" <<'PY'
import socket
import sys

port = int(sys.argv[1])
with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as probe:
    try:
        probe.bind(("127.0.0.1", port))
    except OSError:
        raise SystemExit(1)
PY
}

command -v java >/dev/null || fail "Java 21+ is required"
command -v python3 >/dev/null || fail "Python 3 is required"
command -v curl >/dev/null || fail "curl is required"
command -v psql >/dev/null || fail "PostgreSQL client is required"
[[ -n "${JAR}" ]] || fail "Runnable JAR not found under ${ROOT}/app"
[[ -f "${ROOT}/web/dist/index.html" ]] || fail "Frontend entry file not found: ${ROOT}/web/dist/index.html"

[[ -f "${ENV_FILE}" ]] || fail "Environment file not found: ${ENV_FILE}"
permissions="$(stat -c '%a' "${ENV_FILE}")"
(( (8#${permissions} & 8#077) == 0 )) || fail "Environment file permissions must be 600: ${ENV_FILE}"

set -a
# shellcheck disable=SC1090
source "${ENV_FILE}"
set +a

POSTGRES_HOST="${SAFEOPS_POSTGRES_HOST:-127.0.0.1}"
POSTGRES_PORT="${SAFEOPS_POSTGRES_PORT:-5432}"
POSTGRES_DATABASE="${SAFEOPS_POSTGRES_DATABASE:-safeops}"
POSTGRES_USER="${SAFEOPS_POSTGRES_USER:-safeops}"

if [[ -z "${SAFEOPS_POSTGRES_PASSWORD:-}" ]]; then
  fail "SAFEOPS_POSTGRES_PASSWORD must be configured in ${ENV_FILE}"
fi
export SAFEOPS_POSTGRES_PASSWORD

export SAFEOPS_POSTGRES_URL="${SAFEOPS_POSTGRES_URL:-jdbc:postgresql://${POSTGRES_HOST}:${POSTGRES_PORT}/${POSTGRES_DATABASE}}"
export SAFEOPS_POSTGRES_USER="${POSTGRES_USER}"
export SPRING_PROFILES_ACTIVE="${SPRING_PROFILES_ACTIVE:-demo,postgres}"

PGPASSWORD="${SAFEOPS_POSTGRES_PASSWORD}" \
  psql -h "${POSTGRES_HOST}" -p "${POSTGRES_PORT}" -U "${POSTGRES_USER}" -d "${POSTGRES_DATABASE}" \
  -Atqc 'SELECT 1' >/dev/null || fail "Cannot authenticate to PostgreSQL as ${POSTGRES_USER}"

mkdir -p "${RUNTIME}"
stop_runtime
require_available_port "${BACKEND_PORT}" || fail "Backend port ${BACKEND_PORT} is already in use; inspect it with: ss -ltnp | grep ':${BACKEND_PORT}'"
require_available_port "${CONSOLE_PORT}" || fail "Console port ${CONSOLE_PORT} is already in use; inspect it with: ss -ltnp | grep ':${CONSOLE_PORT}'"

nohup java -jar "${JAR}" \
  --server.port="${BACKEND_PORT}" \
  --spring.profiles.active="${SPRING_PROFILES_ACTIVE}" \
  --ops-agent.planner.mode="${SAFEOPS_PLANNER_MODE:-rule}" \
  >"${RUNTIME}/backend.out.log" 2>"${RUNTIME}/backend.err.log" &
echo $! >"${RUNTIME}/backend.pid"
sleep 1
kill -0 "$(cat "${RUNTIME}/backend.pid")" 2>/dev/null \
  || fail "Backend process exited during startup; inspect ${RUNTIME}/backend.err.log"

nohup python3 "${ROOT}/scripts/demo-web-proxy.py" \
  --directory "${ROOT}/web/dist" --bind 127.0.0.1 --port "${CONSOLE_PORT}" --backend-port "${BACKEND_PORT}" \
  >"${RUNTIME}/console.out.log" 2>"${RUNTIME}/console.err.log" &
echo $! >"${RUNTIME}/console.pid"
sleep 1
kill -0 "$(cat "${RUNTIME}/console.pid")" 2>/dev/null \
  || fail "Console process exited during startup; inspect ${RUNTIME}/console.err.log"

for _ in $(seq 1 90); do
  kill -0 "$(cat "${RUNTIME}/backend.pid")" 2>/dev/null \
    || fail "Backend process exited before becoming healthy; inspect ${RUNTIME}/backend.err.log"
  if curl -fsS "http://127.0.0.1:${BACKEND_PORT}/actuator/health" >/dev/null 2>&1; then
    migrations="$(PGPASSWORD="${SAFEOPS_POSTGRES_PASSWORD}" psql -h "${POSTGRES_HOST}" -p "${POSTGRES_PORT}" -U "${POSTGRES_USER}" -d "${POSTGRES_DATABASE}" -Atqc "SELECT count(*) FROM flyway_schema_history WHERE success" 2>/dev/null || true)"
    echo "SafeOps PostgreSQL mode is ready: http://127.0.0.1:${CONSOLE_PORT}"
    echo "Flyway migrations applied: ${migrations:-unavailable}"
    exit 0
  fi
  sleep 1
done

echo "Backend did not become healthy; inspect ${RUNTIME}/backend.err.log" >&2
stop_runtime
exit 1
