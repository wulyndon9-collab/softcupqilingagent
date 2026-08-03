#!/usr/bin/env bash
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME="$ROOT/.demo-runtime"
BACKEND_PORT="${BACKEND_PORT:-8088}"
FRONTEND_PORT="${FRONTEND_PORT:-5173}"
VM_IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
[[ -n "$VM_IP" ]] || VM_IP='<虚拟机IP>'
FAILED=0

check_process() {
  local name="$1"
  local pid_file="$2"
  local pid=''
  [[ -f "$pid_file" ]] && pid="$(cat "$pid_file")"
  if [[ "$pid" =~ ^[0-9]+$ ]] && kill -0 "$pid" 2>/dev/null \
      && [[ -r "/proc/$pid/cmdline" ]] \
      && tr '\0' ' ' <"/proc/$pid/cmdline" | grep -Fq "$ROOT"; then
    printf '[UP]   %s PID=%s\n' "$name" "$pid"
  else
    printf '[DOWN] %s\n' "$name"
    FAILED=1
  fi
}

check_url() {
  local name="$1"
  local url="$2"
  if curl --fail --silent --max-time 3 "$url" >/dev/null 2>&1; then
    printf '[UP]   %s %s\n' "$name" "$url"
  else
    printf '[DOWN] %s %s\n' "$name" "$url"
    FAILED=1
  fi
}

printf 'SafeOps 演示环境状态\n'
check_process 'Backend process' "$RUNTIME/backend.pid"
check_process 'Frontend process' "$RUNTIME/frontend.pid"
check_url 'Backend health' "http://127.0.0.1:$BACKEND_PORT/actuator/health"
check_url 'Frontend' "http://127.0.0.1:$FRONTEND_PORT/"
printf '\nWindows 浏览器地址: http://%s:%s\n' "$VM_IP" "$FRONTEND_PORT"
printf 'Windows 健康检查: http://%s:%s/actuator/health\n' "$VM_IP" "$BACKEND_PORT"
printf '后端日志: %s/backend.log\n' "$RUNTIME"
printf '前端日志: %s/frontend.log\n' "$RUNTIME"

exit "$FAILED"
