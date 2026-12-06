#!/usr/bin/env bash
# 로컬에서 서비스 전체(PostgreSQL, Spring, Next.js)를 띄워 브라우저로 직접 써 보는 스크립트.
# Ctrl+C로 끝내면 백엔드와 프론트를 내린다. DB는 남겨 두어 다음 실행에서 데이터를 이어 쓴다.
#
#   scripts/run-local.sh             # 가짜 AI (비용 없음)
#   scripts/run-local.sh --real      # 실제 Claude API (ANTHROPIC_API_KEY 환경변수 필요, 사용한 만큼 요금)
#   scripts/run-local.sh --reset     # DB를 지우고 새로 시작 (--real과 함께 써도 된다)
#
# 실제 AI로 띄우는 예: 저장소 루트의 .env.example을 .env로 복사해 키를 채운 뒤
#   scripts/run-local.sh --real
# Windows PowerShell에서는 & "C:\Program Files\Git\bin\bash.exe" scripts/run-local.sh --real
#
# .env(git에서 제외됨)나 터미널 환경변수에서 키를 읽는다. 키를 화면이나 로그에 출력하지 않는다.
# 운영자 화면을 보려면 ADMIN_EMAILS에 가입할 이메일을 넣는다.
#
# 주소: 프론트 http://localhost:3000, 백엔드 http://localhost:8080, API 문서 http://localhost:8080/api/docs
# 포트를 바꾸려면 FRONTEND_PORT, BACKEND_PORT, DB_PORT 환경변수를 쓴다.
# 로그: .local/backend.log, .local/frontend.log
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOGS="$ROOT/.local"
FRONTEND_PORT=${FRONTEND_PORT:-3000}
BACKEND_PORT=${BACKEND_PORT:-8080}
DB_PORT=${DB_PORT:-5433}
PROVIDER=fake
RESET=0

for arg in "$@"; do
  case "$arg" in
    --real) PROVIDER=real ;;
    --reset) RESET=1 ;;
    -h|--help) sed -n '2,19p' "$0"; exit 0 ;;
    *) echo "알 수 없는 옵션: $arg (--real, --reset, --help)"; exit 2 ;;
  esac
done

if [[ -f "$ROOT/.env" ]]; then # 메모장에서 저장한 CRLF 줄끝도 읽도록 CR 문자를 지운다
  set -a
  # shellcheck disable=SC1090
  source <(tr -d '\r' <"$ROOT/.env")
  set +a
fi

if [[ "$PROVIDER" == "real" && -z "${ANTHROPIC_API_KEY:-}" ]]; then
  echo "실제 AI 모드에는 ANTHROPIC_API_KEY 환경변수가 필요합니다."
  echo ".env에 ANTHROPIC_API_KEY=<발급받은 키> 를 넣고 다시 실행하세요 (.env.example 참고)"
  exit 1
fi

mkdir -p "$LOGS"
BACKEND_PID=""
FRONTEND_PID=""

cleanup() {
  echo
  echo "끝내는 중: 백엔드와 프론트를 내립니다 (DB는 남겨 둡니다. 지우려면 다음에 --reset)"
  [[ -n "$FRONTEND_PID" ]] && kill "$FRONTEND_PID" 2>/dev/null || true
  [[ -n "$BACKEND_PID" ]] && kill "$BACKEND_PID" 2>/dev/null || true
}
trap cleanup EXIT INT TERM

port_busy() { # 연결 거부(curl 종료 코드 7)가 아니면 누군가 쓰고 있다. Windows는 닫힌 포트도 약 2초 재시도한 뒤 거부하므로 여유 있게 기다린다
  local code=0
  curl -s -o /dev/null --max-time 6 "http://127.0.0.1:$1" || code=$?
  [[ $code -ne 7 ]]
}
for pair in "$BACKEND_PORT:백엔드:BACKEND_PORT" "$FRONTEND_PORT:프론트:FRONTEND_PORT"; do
  IFS=: read -r p name var <<<"$pair"
  if port_busy "$p"; then
    echo "$name 포트 $p 를 이미 다른 프로세스가 쓰고 있습니다. 종료하거나 $var 로 다른 포트를 지정하세요."
    exit 1
  fi
done

wait_for() { # url, name, seconds
  local url=$1 name=$2 timeout=$3 start=$SECONDS
  until curl -fsS "$url" >/dev/null 2>&1; do
    if (( SECONDS - start > timeout )); then echo "$name 가 ${timeout}초 안에 준비되지 않았습니다. 로그: $LOGS"; return 1; fi
    sleep 2
  done
}

echo "PostgreSQL (포트 $DB_PORT)"
if [[ $RESET == 1 ]]; then
  DB_PORT="$DB_PORT" docker compose -f "$ROOT/docker-compose.yml" down -v >/dev/null 2>&1 || true
fi
DB_PORT="$DB_PORT" docker compose -f "$ROOT/docker-compose.yml" up -d --wait db

echo "백엔드 빌드"
(cd "$ROOT/backend" && ./gradlew --no-daemon -q bootJar)

# 빌드 결과를 그대로 실행하면 E2E(scripts/e2e.sh)가 같은 jar를 다시 빌드할 때 실행 중인 백엔드가 클래스를 읽지 못한다.
# 실행용 사본을 .local에 두고 그 사본을 실행한다
cp "$ROOT/backend/build/libs/app.jar" "$LOGS/app.jar"

echo "백엔드 실행 (AI: $PROVIDER)"
SPRING_PROFILES_ACTIVE=local \
  SPRING_DATASOURCE_URL="jdbc:postgresql://localhost:$DB_PORT/mockinterview" \
  PORT=$BACKEND_PORT LLM_PROVIDER=$PROVIDER \
  APP_FRONTEND_ORIGIN="http://localhost:$FRONTEND_PORT" \
  ADMIN_EMAILS="${ADMIN_EMAILS:-}" \
  java -jar "$LOGS/app.jar" >"$LOGS/backend.log" 2>&1 &
BACKEND_PID=$!
wait_for "http://localhost:$BACKEND_PORT/api/health" "백엔드" 180

echo "프론트 빌드와 실행"
# 프론트도 E2E와 다른 빌드 폴더(.next-local)를 쓴다. E2E가 .next를 다시 빌드해도 이 서버는 그대로다
export NEXT_DIST_DIR=.next-local
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" npm run build >"$LOGS/frontend-build.log" 2>&1) \
  || { tail -n 40 "$LOGS/frontend-build.log"; exit 1; }
(cd "$ROOT/frontend" && BACKEND_URL="http://localhost:$BACKEND_PORT" \
  exec node node_modules/next/dist/bin/next start -p "$FRONTEND_PORT" >"$LOGS/frontend.log" 2>&1) &
FRONTEND_PID=$!
wait_for "http://localhost:$FRONTEND_PORT" "프론트" 120

info=$(curl -fsS "http://localhost:$BACKEND_PORT/api/system/info" || echo "{}")
echo
echo "준비됨: http://localhost:$FRONTEND_PORT"
echo "  서버 정보: $info"
if [[ "$PROVIDER" == "real" ]]; then
  echo "  실제 Claude API로 동작합니다. 가입한 일반 계정으로 쓰세요. 데모 계정은 항상 가짜 AI입니다."
  echo "  응답 시간, 토큰, 오류는 운영자 화면(/admin)이나 .local/backend.log에서 볼 수 있습니다."
fi
echo "  끝내려면 Ctrl+C"
wait "$BACKEND_PID"
