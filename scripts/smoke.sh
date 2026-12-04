#!/usr/bin/env bash
# 배포 후 스모크 테스트 (Issue #11, docs/07-deploy.md).
#
#   scripts/smoke.sh <프론트 주소> [백엔드 주소]
#   scripts/smoke.sh https://mock-interview.vercel.app https://mock-interview-api-1234.herokuapp.com
#   SMOKE_WAIT_SECONDS=180 scripts/smoke.sh <프론트> <백엔드>   # 헬스 체크가 UP이 될 때까지 최대 180초 기다림
#
# 확인 항목
#   1. 프론트 첫 화면 200
#   2. (백엔드 주소를 주면) 백엔드 /api/health가 UP이고 db도 UP
#   3. 프론트를 거친 /api/health가 UP이고 db도 UP (Next.js rewrites, Vercel 프록시 경유)
#   4. 프론트를 거친 /api/system/info 응답
#   5. SSE (ADR-003 검증 항목): 데모 로그인 후 프론트를 거쳐 /api/events에 연결해
#      SSE_WAIT_SECONDS(기본 15초) 안에 이벤트(연결 직후의 CONNECTED)나 heartbeat를 하나라도 받는다.
#      프록시가 스트림을 끊거나 버퍼링하면 아무것도 받지 못해 실패한다. 데모 로그인(DEMO_ACCOUNT_ENABLED=true)이 필요하다.
#
# 하나라도 실패하면 종료 코드 1. 비밀 값을 쓰지 않으며, 쿠키는 임시 파일에 두고 끝나면 지운다.
set -uo pipefail

FRONT=${1:-}
BACKEND=${2:-}
if [[ -z "$FRONT" ]]; then
  echo "사용법: scripts/smoke.sh <프론트 주소> [백엔드 주소]" >&2
  exit 2
fi
FRONT=${FRONT%/}
BACKEND=${BACKEND%/}
WAIT=${SMOKE_WAIT_SECONDS:-0}
SSE_WAIT=${SSE_WAIT_SECONDS:-15}

TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
FAILED=0

pass() { echo " [통과] $1"; }
fail() { echo " [실패] $1"; FAILED=1; }

# 응답 본문을 파일에 받고 HTTP 상태 코드를 출력한다 (연결 실패면 000)
fetch() { # url, out-file, [curl 추가 인자...]
  local url=$1 out=$2
  shift 2
  curl -s -o "$out" -w '%{http_code}' --max-time 20 "$@" "$url" || true
}

# Actuator 응답이 전체 UP이고 db 구성 요소도 UP인지 본다 (JSON 해석은 node, 이 저장소의 필수 도구)
health_up() { # file
  node -e 'const h = JSON.parse(require("fs").readFileSync(process.argv[1], "utf8"));
    process.exit(h.status === "UP" && h.components?.db?.status === "UP" ? 0 : 1);' "$1" 2>/dev/null
}

check_health() { # label, base-url
  local status
  status=$(fetch "$2/api/health" "$TMP/health.json")
  if [[ "$status" == "200" ]] && health_up "$TMP/health.json"; then
    pass "$1 /api/health UP, db UP"
  else
    fail "$1 /api/health 상태 $status, 본문: $(head -c 300 "$TMP/health.json" 2>/dev/null)"
  fi
}

echo "▶ 스모크 테스트: 프론트 $FRONT${BACKEND:+, 백엔드 $BACKEND}"

if (( WAIT > 0 )); then
  target=${BACKEND:-$FRONT}
  echo " $target/api/health 가 UP이 될 때까지 최대 ${WAIT}초 기다립니다"
  start=$SECONDS
  until [[ "$(fetch "$target/api/health" "$TMP/wait.json")" == "200" ]] && health_up "$TMP/wait.json"; do
    if (( SECONDS - start >= WAIT )); then echo " ${WAIT}초 안에 UP이 되지 않았습니다"; break; fi
    sleep 5
  done
fi

# 1. 프론트 첫 화면
status=$(fetch "$FRONT/" "$TMP/index.html")
[[ "$status" == "200" ]] && pass "프론트 첫 화면 200" || fail "프론트 첫 화면 상태 $status"

# 2, 3. 헬스 체크 (백엔드 직접, 프론트 경유)
[[ -n "$BACKEND" ]] && check_health "백엔드" "$BACKEND"
check_health "프론트 경유" "$FRONT"

# 4. 시스템 정보
status=$(fetch "$FRONT/api/system/info" "$TMP/info.json")
if [[ "$status" == "200" ]] && grep -q '"version"' "$TMP/info.json"; then
  pass "프론트 경유 /api/system/info 200 ($(tr -d '\n' <"$TMP/info.json" | head -c 120))"
else
  fail "프론트 경유 /api/system/info 상태 $status"
fi

# 5. SSE: 데모 로그인 후 프론트를 거쳐 스트림 연결
status=$(fetch "$FRONT/api/auth/demo" "$TMP/demo.json" -X POST -c "$TMP/cookies.txt")
if [[ "$status" != "200" ]]; then
  fail "데모 로그인 상태 $status (SSE 확인에는 DEMO_ACCOUNT_ENABLED=true가 필요하다)"
else
  pass "데모 로그인 200"
  # 스트림은 끝나지 않으므로 SSE_WAIT초 뒤 curl이 시간 초과(28)로 끝나는 것이 정상이다
  curl -s -N --max-time "$SSE_WAIT" -b "$TMP/cookies.txt" -H "Accept: text/event-stream" \
    -D "$TMP/events.headers" -o "$TMP/events.txt" "$FRONT/api/events" || true
  sse_status=$(head -n 1 "$TMP/events.headers" 2>/dev/null | tr -d '\r')
  if ! grep -qi '^content-type: *text/event-stream' "$TMP/events.headers" 2>/dev/null; then
    fail "SSE 응답이 text/event-stream이 아님 (${sse_status:-응답 없음})"
  elif grep -qE '^event: ?CONNECTED|^:heartbeat|^: ?heartbeat|^event:' "$TMP/events.txt" 2>/dev/null; then
    pass "SSE: ${SSE_WAIT}초 안에 프록시를 거쳐 이벤트를 받음 ($(grep -cE '^event:|^:' "$TMP/events.txt")개)"
  else
    fail "SSE: ${SSE_WAIT}초 동안 아무 이벤트도 받지 못함 (프록시가 스트림을 버퍼링하거나 끊는 것으로 보임, ADR-003)"
  fi
fi

if (( FAILED )); then
  echo "스모크 테스트 실패"
  exit 1
fi
echo "스모크 테스트 통과"
