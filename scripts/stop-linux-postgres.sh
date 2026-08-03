#!/usr/bin/env bash
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME="${ROOT}/.runtime"
BACKEND_PORT="${BACKEND_PORT:-8088}"
CONSOLE_PORT="${CONSOLE_PORT:-15175}"

stop_owned_process() {
  local name="$1"
  local pid_file="${RUNTIME}/${name}.pid"

  if [[ ! -f "${pid_file}" ]]; then
    echo "[safeops-postgres] ${name} is not running (PID file absent)"
    return 0
  fi

  local pid
  pid="$(cat "${pid_file}" 2>/dev/null || true)"
  if [[ ! "${pid}" =~ ^[0-9]+$ ]]; then
    echo "[safeops-postgres] ${name} has an invalid PID file; removing it"
    rm -f "${pid_file}"
    return 0
  fi

  if ! kill -0 "${pid}" 2>/dev/null; then
    echo "[safeops-postgres] ${name} is already stopped"
    rm -f "${pid_file}"
    return 0
  fi

  if [[ ! -r "/proc/${pid}/cmdline" ]] \
    || ! tr '\0' ' ' <"/proc/${pid}/cmdline" | grep -Fq "${ROOT}"; then
    echo "[safeops-postgres] refusing to stop ${name}: PID ${pid} is not owned by this project" >&2
    rm -f "${pid_file}"
    return 1
  fi

  kill "${pid}" 2>/dev/null || true
  for _ in $(seq 1 10); do
    if ! kill -0 "${pid}" 2>/dev/null; then
      rm -f "${pid_file}"
      echo "[safeops-postgres] stopped ${name} PID ${pid}"
      return 0
    fi
    sleep 1
  done

  kill -9 "${pid}" 2>/dev/null || true
  rm -f "${pid_file}"
  echo "[safeops-postgres] force-stopped ${name} PID ${pid}"
}

stop_stale_safeops_listener() {
  local name="$1"
  local port="$2"
  command -v fuser >/dev/null 2>&1 || return 0

  local pid cmdline marker
  marker="qilingos-safeops-agent"
  if [[ "${name}" == "console" ]]; then
    marker="demo-web-proxy.py"
  fi

  while IFS= read -r pid; do
    [[ "${pid}" =~ ^[0-9]+$ && "${pid}" != "${port}" ]] || continue
    [[ -r "/proc/${pid}/cmdline" ]] || continue
    cmdline="$(tr '\0' ' ' <"/proc/${pid}/cmdline")"
    if [[ "${cmdline}" != *"${marker}"* ]]; then
      echo "[safeops-postgres] refusing to stop ${name} listener PID ${pid}: it is not a SafeOps ${name} process" >&2
      continue
    fi

    echo "[safeops-postgres] stopping stale SafeOps ${name} listener PID ${pid} on port ${port}"
    kill "${pid}" 2>/dev/null || true
    for _ in $(seq 1 10); do
      kill -0 "${pid}" 2>/dev/null || break
      sleep 1
    done
    kill -0 "${pid}" 2>/dev/null && kill -9 "${pid}" 2>/dev/null || true
  done < <(fuser -n tcp "${port}" 2>/dev/null | tr -cs '0-9' '\n')
}

stop_owned_process console
stop_owned_process backend
stop_stale_safeops_listener console "${CONSOLE_PORT}"
stop_stale_safeops_listener backend "${BACKEND_PORT}"
