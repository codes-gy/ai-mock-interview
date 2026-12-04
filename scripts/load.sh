#!/usr/bin/env bash
# k6 부하 테스트 실행 (Issue #23). k6가 설치되어 있으면 그대로, 없으면 Docker 이미지(grafana/k6)로 실행한다.
#
#   KEEP_UP=1 scripts/e2e.sh                                   # 먼저 서버를 띄운다 (첫 줄에 백엔드 포트가 나온다)
#   scripts/load.sh http://localhost:<백엔드 포트>              # 기본 시나리오 load/interview-start.js
#   VUS=50 PARALLEL=5 scripts/load.sh http://localhost:18015   # 사용자 수, 사용자당 동시 요청 수
#
# 결과 요약은 load/results/<시나리오>-summary.json에도 남긴다(커밋하지 않음).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
BASE_URL=${1:-http://localhost:8080}
SCRIPT=${2:-interview-start.js}
K6_IMAGE=${K6_IMAGE:-grafana/k6:1.0.0}
mkdir -p "$ROOT/load/results"
SUMMARY="results/${SCRIPT%.js}-summary.json"

ENV_ARGS=()
for name in VUS PARALLEL P95_MS PREPARE_SECONDS; do
  [[ -n "${!name:-}" ]] && ENV_ARGS+=(-e "$name=${!name}")
done

if command -v k6 >/dev/null 2>&1; then
  cd "$ROOT/load"
  exec k6 run -e "BASE_URL=$BASE_URL" "${ENV_ARGS[@]}" --summary-export "$SUMMARY" "$SCRIPT"
fi

# 컨테이너 안에서 localhost는 컨테이너 자신이므로 호스트 주소로 바꾼다
DOCKER_URL=${BASE_URL/localhost/host.docker.internal}
DOCKER_URL=${DOCKER_URL/127.0.0.1/host.docker.internal}
LOAD_DIR="$ROOT/load"
command -v cygpath >/dev/null 2>&1 && LOAD_DIR=$(cygpath -w "$LOAD_DIR") # Windows Git Bash
MSYS_NO_PATHCONV=1 exec docker run --rm -i --add-host=host.docker.internal:host-gateway \
  -v "$LOAD_DIR:/load" -w /load \
  -e "BASE_URL=$DOCKER_URL" "${ENV_ARGS[@]}" \
  "$K6_IMAGE" run --summary-export "$SUMMARY" "$SCRIPT"
