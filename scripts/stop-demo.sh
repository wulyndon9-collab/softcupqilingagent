#!/usr/bin/env bash
set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME="$ROOT/.demo-runtime"

stop_pid() {
  local name="$1"
  local pid_file="$2"
  if [[ ! -f "$pid_file" ]]; then
    printf '[SafeOps] %s 没有 PID 文件。\n' "$name"
    return
  fi

  local pid
  pid="$(cat "$pid_file")"
  if [[ ! "$pid" =~ ^[0-9]+$ ]]; then
    printf '[SafeOps] %s PID 文件无效，已清理。\n' "$name"
    rm -f "$pid_file"
    return
  fi

  if ! kill -0 "$pid" 2>/dev/null; then
    printf '[SafeOps] %s 已停止，清理旧 PID。\n' "$name"
    rm -f "$pid_file"
    return
  fi

  if [[ ! -r "/proc/$pid/cmdline" ]] \
      || ! tr '\0' ' ' <"/proc/$pid/cmdline" | grep -Fq "$ROOT"; then
    printf '[SafeOps] %s PID=%s 不属于当前项目，只清理旧 PID 文件。\n' "$name" "$pid"
    rm -f "$pid_file"
    return
  fi

  printf '[SafeOps] 正在停止 %s (PID %s)...\n' "$name" "$pid"
  kill "$pid" 2>/dev/null || true
  for _ in {1..20}; do
    if ! kill -0 "$pid" 2>/dev/null; then
      rm -f "$pid_file"
      printf '[SafeOps] %s 已停止。\n' "$name"
      return
    fi
    sleep 0.5
  done

  printf '[SafeOps] %s 未正常退出，强制终止。\n' "$name"
  kill -9 "$pid" 2>/dev/null || true
  rm -f "$pid_file"
}

stop_pid '前端' "$RUNTIME/frontend.pid"
stop_pid '后端' "$RUNTIME/backend.pid"
