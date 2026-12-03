#!/usr/bin/env bash
# E2E: PostgreSQL(docker compose) + Spring(jar) + Next.js(production build)를 띄우고 Playwright를 실행한다.
#
#   scripts/e2e.sh              # 전체 실행 후 정리
#   KEEP_UP=1 scripts/e2e.sh    # 실행 후 서버와 DB를 남겨 둔다 (디버깅용)
#
# 로그: e2e/.logs/backend.log, e2e/.logs/frontend.log
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOGS="$ROOT/e2e/.logs"
BACKEND_PORT=8080
FRONTEND_PORT=3000
mkdir -p "$LOGS"

BACKEND_PID=""
FRONTEND_PID=""

cleanup() {
  local code=$?
  if [[ "${KEEP_UP:-0}" != "1" ]]; then
    [[ -n "$FRONTEND_PID" ]] && kill "$FRONTEND_PID" 2>/dev/null || true
    [[ -n "$BACKEND_PID" ]] && kill "$BACKEND_PID" 2>/dev/null || true
    docker compose -f "$ROOT/docker-compose.yml" down -v >/dev/null 2>&1 || true
  fi
  if [[ $code -ne 0 ]]; then
    echo "::group::backend.log (마지막 80줄)"; tail -n 80 "$LOGS/backend.log" 2>/dev/null || true; echo "::endgroup::"
    echo "::group::frontend.log (마지막 40줄)"; tail -n 40 "$LOGS/frontend.log" 2>/dev/null || true; echo "::endgroup::"
  fi
  exit $code
}
trap cleanup EXIT

wait_for() { # url, name, seconds
  local url=$1 name=$2 timeout=${3:-120} start=$SECONDS
  until curl -fsS "$url" >/dev/null 2>&1; do
    if (( SECONDS - start > timeout )); then echo "✗ $name 가 ${timeout}초 안에 준비되지 않았습니다: $url"; return 1; fi
    sleep 2
  done
  echo "✓ $name 준비됨"
}

echo "▶ PostgreSQL"
docker compose -f "$ROOT/docker-compose.yml" down -v >/dev/null 2>&1 || true
docker compose -f "$ROOT/docker-compose.yml" up -d --wait db

echo "▶ 백엔드 빌드·실행"
(cd "$ROOT/backend" && ./gradlew --no-daemon -q bootJar)
LLM_PROVIDER=fake LLM_FAKE_CONTROL_ENABLED=true PORT=$BACKEND_PORT \
  java -jar "$ROOT/backend/build/libs/app.jar" >"$LOGS/backend.log" 2>&1 &
BACKEND_PID=$!
wait_for "http://localhost:$BACKEND_PORT/api/health" "백엔드" 180

echo "▶ 프론트엔드 빌드·실행"
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" npm run build >"$LOGS/frontend-build.log" 2>&1) \
  || { tail -n 60 "$LOGS/frontend-build.log"; exit 1; }
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" \
  node node_modules/next/dist/bin/next start -p $FRONTEND_PORT >"$LOGS/frontend.log" 2>&1) &
FRONTEND_PID=$!
wait_for "http://localhost:$FRONTEND_PORT" "프론트엔드" 120

echo "▶ Playwright"
cd "$ROOT/e2e"
E2E_BASE_URL="http://localhost:$FRONTEND_PORT" npx playwright test "$@"
