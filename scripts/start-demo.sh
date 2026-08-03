#!/usr/bin/env bash
set -Eeuo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUNTIME="$ROOT/.demo-runtime"
BACKEND_PORT="${BACKEND_PORT:-8088}"
FRONTEND_PORT="${FRONTEND_PORT:-5173}"
BIND_ADDRESS="${BIND_ADDRESS:-0.0.0.0}"
SKIP_BUILD="${SKIP_BUILD:-false}"
RAG_MODE="${RAG_MODE:-memory}"

mkdir -p "$RUNTIME"

log() { printf '[SafeOps] %s\n' "$*"; }
fail() { printf '[SafeOps] ERROR: %s\n' "$*" >&2; exit 1; }
require_command() { command -v "$1" >/dev/null 2>&1 || fail "缺少命令 $1。"; }

pid_running() {
  local pid_file="$1"
  [[ -f "$pid_file" ]] || return 1
  local pid
  pid="$(cat "$pid_file")"
  [[ "$pid" =~ ^[0-9]+$ ]] || return 1
  kill -0 "$pid" 2>/dev/null || return 1
  [[ -r "/proc/$pid/cmdline" ]] || return 1
  tr '\0' ' ' <"/proc/$pid/cmdline" | grep -Fq "$ROOT"
}

wait_for_health() {
  local url="$1"
  local attempts="${2:-60}"
  for ((attempt = 1; attempt <= attempts; attempt++)); do
    if curl --fail --silent --max-time 2 "$url" 2>/dev/null | grep -q '"status":"UP"'; then
      return 0
    fi
    sleep 1
  done
  return 1
}

cleanup_failed_start() { "$ROOT/scripts/stop-demo.sh" >/dev/null 2>&1 || true; }
trap cleanup_failed_start ERR

for command in java curl; do require_command "$command"; done

if command -v systemctl >/dev/null 2>&1 && [[ -f "$ROOT/deploy/safeops-judge-demo.service" ]]; then
  log 'Preparing the unprivileged systemd user service used by the approval demo...'
  mkdir -p "$HOME/.config/systemd/user"
  cp "$ROOT/deploy/safeops-judge-demo.service" "$HOME/.config/systemd/user/safeops-judge-demo.service"
  systemctl --user daemon-reload
  systemctl --user enable --now safeops-judge-demo.service >/dev/null
  systemctl --user is-active --quiet safeops-judge-demo.service \
    || fail 'safeops-judge-demo.service did not become active.'
fi

JAVA_MAJOR="$(java -version 2>&1 | sed -n '1s/.*version "\([0-9][0-9]*\).*/\1/p')"
[[ "$JAVA_MAJOR" =~ ^[0-9]+$ ]] || fail '无法识别 Java 版本。'
(( JAVA_MAJOR >= 21 )) || fail "需要 Java 21 或更高版本，当前为 Java $JAVA_MAJOR。"

if pid_running "$RUNTIME/backend.pid" || pid_running "$RUNTIME/frontend.pid"; then
  fail '演示服务已经运行。请先执行 scripts/status-demo.sh，或 scripts/stop-demo.sh 后重试。'
fi

JAR="$(find "$ROOT/target" -maxdepth 1 -type f -name 'qilingos-safeops-agent-*.jar' ! -name '*.original' -print -quit 2>/dev/null || true)"
if [[ "$SKIP_BUILD" != "true" ]] && command -v mvn >/dev/null 2>&1; then
  log '检测到 Maven，构建后端 JAR（跳过测试）...'
  (cd "$ROOT" && mvn -B -DskipTests package)
  JAR="$(find "$ROOT/target" -maxdepth 1 -type f -name 'qilingos-safeops-agent-*.jar' ! -name '*.original' -print -quit 2>/dev/null || true)"
elif [[ -n "$JAR" ]]; then
  log '使用预构建后端 JAR。'
else
  fail '没有 Maven，也没有预构建 JAR。'
fi
[[ -n "$JAR" && -f "$JAR" ]] || fail '没有找到可执行 JAR。'

WEB_MODE=''
if [[ -f "$ROOT/web/dist/index.html" ]] && command -v python3 >/dev/null 2>&1; then
  WEB_MODE='static'
elif command -v npm >/dev/null 2>&1; then
  WEB_MODE='vite'
  if [[ ! -d "$ROOT/web/node_modules" ]]; then
    log '安装前端锁定依赖...'
    (cd "$ROOT/web" && npm ci)
  fi
else
  fail '没有预构建 web/dist，也没有 npm。'
fi

BACKEND_ARGS=(
  --server.address="$BIND_ADDRESS"
  --server.port="$BACKEND_PORT"
  --ops-agent.planner.mode=rule
)
case "$RAG_MODE" in
  memory)
    BACKEND_ARGS+=(--spring.profiles.active=demo)
    ;;
  milvus)
    BACKEND_ARGS+=(
      --spring.profiles.active=demo,rag-milvus
      --ops-agent.rag.embedding-provider=deterministic
      --ops-agent.rag.embedding-model=deterministic-demo-32
      --ops-agent.rag.milvus-dimension=32
      --ops-agent.rag.milvus-collection=safeops_demo
      --ops-agent.rag.milvus-auto-create-collection=true
      --ops-agent.rag.milvus-validate-index=true
    )
    ;;
  *)
    fail "RAG_MODE 必须是 memory 或 milvus，当前为 $RAG_MODE。"
    ;;
esac

log "启动后端 $BIND_ADDRESS:$BACKEND_PORT（RAG=$RAG_MODE）..."
nohup java -jar "$JAR" "${BACKEND_ARGS[@]}" >"$RUNTIME/backend.log" 2>&1 &
echo "$!" >"$RUNTIME/backend.pid"

if ! wait_for_health "http://127.0.0.1:$BACKEND_PORT/actuator/health" "${BACKEND_HEALTH_ATTEMPTS:-300}"; then
  printf '\n[SafeOps] 后端启动失败，最后 80 行日志：\n' >&2
  tail -n 80 "$RUNTIME/backend.log" >&2 || true
  fail '后端未在允许的等待时间内健康。'
fi

log "启动前端 $BIND_ADDRESS:$FRONTEND_PORT（$WEB_MODE）..."
if [[ "$WEB_MODE" == 'static' ]]; then
  nohup python3 "$ROOT/scripts/demo-web-proxy.py" \
    --directory "$ROOT/web/dist" \
    --bind "$BIND_ADDRESS" \
    --port "$FRONTEND_PORT" \
    --backend-port "$BACKEND_PORT" \
    >"$RUNTIME/frontend.log" 2>&1 &
  echo "$!" >"$RUNTIME/frontend.pid"
else
  (
    cd "$ROOT/web"
    nohup env VITE_SAFEOPS_PROXY_TARGET="http://127.0.0.1:$BACKEND_PORT" \
      VITE_SAFEOPS_AUTH_MODE=demo \
      VITE_SAFEOPS_DEMO_ROLES=OPERATOR,APPROVER,EXECUTOR,AUDITOR,ADMIN \
      VITE_SAFEOPS_API_BASE_URL= \
      npm run dev:demo -- --host "$BIND_ADDRESS" --port "$FRONTEND_PORT" \
      >"$RUNTIME/frontend.log" 2>&1 &
    echo "$!" >"$RUNTIME/frontend.pid"
  )
fi

for ((attempt = 1; attempt <= 30; attempt++)); do
  if curl --fail --silent --max-time 2 "http://127.0.0.1:$FRONTEND_PORT/" >/dev/null 2>&1; then break; fi
  if (( attempt == 30 )); then
    printf '\n[SafeOps] 前端启动失败，最后 80 行日志：\n' >&2
    tail -n 80 "$RUNTIME/frontend.log" >&2 || true
    fail '前端未在 30 秒内就绪。'
  fi
  sleep 1
done

trap - ERR
VM_IP="$(hostname -I 2>/dev/null | awk '{print $1}')"
[[ -n "$VM_IP" ]] || VM_IP='<虚拟机IP>'

printf '\nSafeOps 演示环境已启动。\n'
printf '  Windows 浏览器: http://%s:%s\n' "$VM_IP" "$FRONTEND_PORT"
printf '  Backend Health: http://%s:%s/actuator/health\n' "$VM_IP" "$BACKEND_PORT"
printf '  Backend Log:    %s/backend.log\n' "$RUNTIME"
printf '  Frontend Log:   %s/frontend.log\n' "$RUNTIME"
printf '  查看状态:       %s/scripts/status-demo.sh\n' "$ROOT"
printf '  停止服务:       %s/scripts/stop-demo.sh\n\n' "$ROOT"
