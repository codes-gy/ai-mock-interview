#!/usr/bin/env bash
# E2E: PostgreSQL(docker compose) + Spring(jar) + Next.js(production build)를 띄우고 Playwright를 실행한다.
#
#   scripts/e2e.sh              # 전체 실행 후 정리
#   KEEP_UP=1 scripts/e2e.sh    # 실행 후 서버와 DB를 남겨 둔다 (디버깅용)
#   E2E_FRONTEND_PORT=3100 E2E_BACKEND_PORT=8180 scripts/e2e.sh   # 다른 포트로 실행
#
# 로그: e2e/.logs/backend.log, e2e/.logs/frontend.log
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOGS="$ROOT/e2e/.logs"
BACKEND_PORT=${E2E_BACKEND_PORT:-8080}
FRONTEND_PORT=${E2E_FRONTEND_PORT:-3000}
mkdir -p "$LOGS"

BACKEND_PID=""
FRONTEND_PID=""
DB_STARTED=0

cleanup() {
  local code=$?
  if [[ "${KEEP_UP:-0}" != "1" ]]; then
    [[ -n "$FRONTEND_PID" ]] && kill "$FRONTEND_PID" 2>/dev/null || true
    [[ -n "$BACKEND_PID" ]] && kill "$BACKEND_PID" 2>/dev/null || true
    # 이 실행이 띄운 DB만 내린다 (포트 검사에서 멈췄으면 다른 실행의 DB를 건드리지 않음)
    [[ "$DB_STARTED" == "1" ]] && { docker compose -f "$ROOT/docker-compose.yml" down -v >/dev/null 2>&1 || true; }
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

# 이미 다른 서버가 포트를 쓰고 있으면 그 서버를 대상으로 테스트하게 되므로 바로 멈춘다.
ensure_port_free() { # port, name, env-name
  local code=0
  curl -s -o /dev/null --max-time 3 "http://localhost:$1" || code=$?
  if [[ $code -ne 7 ]]; then
    echo "✗ $2 포트 $1 을(를) 이미 다른 프로세스가 쓰고 있습니다. 종료하거나 E2E_${3}_PORT로 다른 포트를 지정하세요."
    exit 1
  fi
}
ensure_port_free "$BACKEND_PORT" "백엔드" BACKEND
ensure_port_free "$FRONTEND_PORT" "프론트엔드" FRONTEND

echo "▶ PostgreSQL"
DB_STARTED=1
docker compose -f "$ROOT/docker-compose.yml" down -v >/dev/null 2>&1 || true
docker compose -f "$ROOT/docker-compose.yml" up -d --wait db

echo "▶ 백엔드 빌드·실행"
(cd "$ROOT/backend" && ./gradlew --no-daemon -q bootJar)
# 인증: 로컬 http이므로 Secure 쿠키를 끄고, 토큰 자동 갱신을 검증하도록 액세스 토큰 만료를 짧게(기본 5초) 둔다.
# ADMIN_EMAILS는 운영자 권한 E2E용 가짜 주소다.
LLM_PROVIDER=fake LLM_FAKE_CONTROL_ENABLED=true PORT=$BACKEND_PORT \
  JWT_SECRET="e2e-only-jwt-secret-not-for-production-use" \
  APP_AUTH_COOKIE_SECURE=false ACCESS_TOKEN_TTL="${E2E_ACCESS_TOKEN_TTL:-5s}" \
  DEMO_ACCOUNT_ENABLED=true ADMIN_EMAILS="e2e-admin@example.test" \
  APP_FRONTEND_ORIGIN="http://localhost:$FRONTEND_PORT" \
  java -jar "$ROOT/backend/build/libs/app.jar" >"$LOGS/backend.log" 2>&1 &
BACKEND_PID=$!
wait_for "http://localhost:$BACKEND_PORT/api/health" "백엔드" 180

echo "▶ 프론트엔드 빌드·실행"
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" npm run build >"$LOGS/frontend-build.log" 2>&1) \
  || { tail -n 60 "$LOGS/frontend-build.log"; exit 1; }
# exec: 기록한 PID가 서브셸이 아니라 node 자신이 되도록 한다 (정리할 때 node가 남지 않게)
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" \
  exec node node_modules/next/dist/bin/next start -p $FRONTEND_PORT >"$LOGS/frontend.log" 2>&1) &
FRONTEND_PID=$!
wait_for "http://localhost:$FRONTEND_PORT" "프론트엔드" 120

echo "▶ Playwright"
cd "$ROOT/e2e"
E2E_BASE_URL="http://localhost:$FRONTEND_PORT" npx playwright test "$@"
