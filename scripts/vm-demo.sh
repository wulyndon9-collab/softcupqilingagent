#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ACTION="${1:-start}"
export BACKEND_PORT="${BACKEND_PORT:-18088}"
export FRONTEND_PORT="${FRONTEND_PORT:-15173}"
export SKIP_BUILD="${SKIP_BUILD:-true}"
export RAG_MODE="${RAG_MODE:-memory}"

case "$ACTION" in
  start)
    exec "$ROOT/scripts/start-demo.sh"
    ;;
  stop)
    exec "$ROOT/scripts/stop-demo.sh"
    ;;
  restart)
    "$ROOT/scripts/stop-demo.sh"
    exec "$ROOT/scripts/start-demo.sh"
    ;;
  status)
    exec "$ROOT/scripts/status-demo.sh"
    ;;
  *)
    printf '用法: %s {start|stop|restart|status}\n' "$0" >&2
    exit 2
    ;;
esac
