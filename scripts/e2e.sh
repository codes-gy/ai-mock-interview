#!/usr/bin/env bash
# E2E: PostgreSQL(docker compose) + Spring(jar) + Next.js(production build)를 띄우고 Playwright를 실행한다.
#
#   scripts/e2e.sh              # 전체 실행 후 정리
#   KEEP_UP=1 scripts/e2e.sh    # 실행 후 서버와 DB를 남겨 둔다 (디버깅용)
#   E2E_FRONTEND_PORT=3100 E2E_BACKEND_PORT=8180 E2E_DB_PORT=25433 scripts/e2e.sh   # 포트를 직접 지정
#
# 작업 폴더마다 독립된 DB와 포트를 쓴다 (Issue #45). 작업 폴더 경로의 해시로 슬롯(0부터 99)을 정하고
# compose 프로젝트 이름과 DB, 백엔드, 프론트 포트를 만든다. 여러 작업 폴더에서 동시에 돌려도
# 서로의 DB를 내리거나 같은 포트를 쓰지 않는다. 환경변수로 하나씩 덮어쓸 수 있다.
#   E2E_COMPOSE_PROJECT  기본 ai-mock-interview-e2e-<경로 해시>
#   E2E_DB_PORT          기본 25400 + 슬롯
#   E2E_BACKEND_PORT     기본 18000 + 슬롯
#   E2E_FRONTEND_PORT    기본 13000 + 슬롯
# CI(GITHUB_ACTIONS=true)는 작업 폴더가 하나뿐이므로 예전 값(ai-mock-interview, 5433, 8080, 3000)을 그대로 쓴다.
# 로컬 개발용 `docker compose up -d --wait db`(프로젝트 ai-mock-interview, 포트 5433)와도 겹치지 않는다.
#
# 로그: e2e/.logs/backend.log, e2e/.logs/frontend.log
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOGS="$ROOT/e2e/.logs"

if [[ "${GITHUB_ACTIONS:-}" == "true" ]]; then
  DEFAULT_PROJECT="ai-mock-interview"
  DEFAULT_DB_PORT=5433
  DEFAULT_BACKEND_PORT=8080
  DEFAULT_FRONTEND_PORT=3000
else
  PATH_HASH=$(printf '%s' "$ROOT" | cksum | cut -d' ' -f1)
  SLOT=$(( PATH_HASH % 100 ))
  DEFAULT_PROJECT="ai-mock-interview-e2e-$(printf '%08x' "$PATH_HASH")"
  DEFAULT_DB_PORT=$(( 25400 + SLOT ))
  DEFAULT_BACKEND_PORT=$(( 18000 + SLOT ))
  DEFAULT_FRONTEND_PORT=$(( 13000 + SLOT ))
fi
COMPOSE_PROJECT=${E2E_COMPOSE_PROJECT:-$DEFAULT_PROJECT}
DB_PORT=${E2E_DB_PORT:-$DEFAULT_DB_PORT}
BACKEND_PORT=${E2E_BACKEND_PORT:-$DEFAULT_BACKEND_PORT}
FRONTEND_PORT=${E2E_FRONTEND_PORT:-$DEFAULT_FRONTEND_PORT}
mkdir -p "$LOGS"

# compose 명령은 항상 이 실행의 프로젝트만 대상으로 한다 (다른 작업 폴더의 DB를 내리지 않는다)
compose() { DB_PORT="$DB_PORT" docker compose -p "$COMPOSE_PROJECT" -f "$ROOT/docker-compose.yml" "$@"; }

BACKEND_PID=""
FRONTEND_PID=""
DB_STARTED=0

cleanup() {
  local code=$?
  if [[ "${KEEP_UP:-0}" != "1" ]]; then
    [[ -n "$FRONTEND_PID" ]] && kill "$FRONTEND_PID" 2>/dev/null || true
    [[ -n "$BACKEND_PID" ]] && kill "$BACKEND_PID" 2>/dev/null || true
    # 이 실행이 띄운 DB만 내린다 (포트 검사에서 멈췄으면 아무것도 건드리지 않음)
    [[ "$DB_STARTED" == "1" ]] && { compose down -v >/dev/null 2>&1 || true; }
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
    if (( SECONDS - start > timeout )); then echo " $name 가 ${timeout}초 안에 준비되지 않았습니다: $url"; return 1; fi
    sleep 2
  done
  echo " $name 준비됨"
}

# 이미 다른 프로세스가 포트를 쓰고 있으면 그 서버를 대상으로 테스트하게 되므로 바로 멈춘다.
# curl 종료 코드 7(연결 거부)만 "비어 있음"으로 본다. HTTP가 아닌 서버(PostgreSQL)도 7이 아니므로 사용 중으로 잡힌다.
ensure_port_free() { # port, name, env-name
  local code=0
  curl -s -o /dev/null --max-time 3 "http://localhost:$1" || code=$?
  if [[ $code -ne 7 ]]; then
    echo " $2 포트 $1 을(를) 이미 다른 프로세스가 쓰고 있습니다. 종료하거나 E2E_${3}_PORT로 다른 포트를 지정하세요."
    exit 1
  fi
}

echo "▶ 작업 폴더 격리: compose 프로젝트 $COMPOSE_PROJECT, DB $DB_PORT, 백엔드 $BACKEND_PORT, 프론트엔드 $FRONTEND_PORT"
ensure_port_free "$DB_PORT" "DB" DB
ensure_port_free "$BACKEND_PORT" "백엔드" BACKEND
ensure_port_free "$FRONTEND_PORT" "프론트엔드" FRONTEND

echo "▶ PostgreSQL"
DB_STARTED=1
compose down -v >/dev/null 2>&1 || true # 같은 프로젝트(이 작업 폴더)의 이전 실행이 남긴 것만 지운다
compose up -d --wait db

echo "▶ 백엔드 빌드, 실행"
(cd "$ROOT/backend" && ./gradlew --no-daemon -q bootJar)
# 인증: 로컬 http이므로 Secure 쿠키를 끄고, 토큰 자동 갱신을 검증하도록 액세스 토큰 만료를 짧게(기본 5초) 둔다.
# 테스트마다 계정을 만들므로 IP당 가입 제한은 크게 늘린다. PROXY_SECRET은 프론트와 백엔드에 같은 E2E 전용 값을 준다(REQ-AUTH-06).
# ADMIN_EMAILS는 운영자 권한 E2E용 가짜 주소다. 공고 주소 E2E는 같은 컴퓨터의 예시 공고 페이지를 읽으므로 내부 주소를 허용한다(ADR-017).
PROXY_SECRET="e2e-only-proxy-secret-not-for-production"
SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:$DB_PORT/mockinterview" \
  LLM_PROVIDER=fake LLM_FAKE_CONTROL_ENABLED=true PAYMENT_FAKE_CONTROL_ENABLED=true PORT=$BACKEND_PORT \
  JWT_SECRET="e2e-only-jwt-secret-not-for-production-use" \
  APP_AUTH_COOKIE_SECURE=false ACCESS_TOKEN_TTL="${E2E_ACCESS_TOKEN_TTL:-5s}" \
  DEMO_ACCOUNT_ENABLED=true ADMIN_EMAILS="e2e-admin@example.test" \
  JOB_POSTING_FETCH_ALLOW_PRIVATE_HOSTS=true \
  SIGNUP_LIMIT_PER_IP=100000 PROXY_SECRET="$PROXY_SECRET" \
  APP_FRONTEND_ORIGIN="http://localhost:$FRONTEND_PORT" \
  java -jar "$ROOT/backend/build/libs/app.jar" >"$LOGS/backend.log" 2>&1 &
BACKEND_PID=$!
wait_for "http://localhost:$BACKEND_PORT/api/health" "백엔드" 180

echo "▶ 프론트엔드 빌드, 실행"
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" npm run build >"$LOGS/frontend-build.log" 2>&1) \
  || { tail -n 60 "$LOGS/frontend-build.log"; exit 1; }
# exec: 기록한 PID가 서브셸이 아니라 node 자신이 되도록 한다 (정리할 때 node가 남지 않게)
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" PROXY_SECRET="$PROXY_SECRET" \
  exec node node_modules/next/dist/bin/next start -p $FRONTEND_PORT >"$LOGS/frontend.log" 2>&1) &
FRONTEND_PID=$!
wait_for "http://localhost:$FRONTEND_PORT" "프론트엔드" 120

echo "▶ Playwright"
cd "$ROOT/e2e"
E2E_BASE_URL="http://localhost:$FRONTEND_PORT" npx playwright test "$@"
