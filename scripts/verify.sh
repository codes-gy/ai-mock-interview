#!/usr/bin/env bash
# 전체 검증: 에이전트의 작업 완료 조건 (AGENTS.md)
#
#   scripts/verify.sh          # 백엔드(단위, 아키텍처, 통합) + 계약 + 프론트(lint, 타입, 테스트, 빌드)
#   scripts/verify.sh --e2e    # 위 + E2E
#
# 첫 번째 실패에서 멈추고, 어떤 단계가 실패했는지 마지막에 알려 준다.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
STEP=""
trap 'if [[ $? -ne 0 ]]; then echo; echo " 검증 실패 단계: $STEP"; echo "  실패 로그를 읽고 원인을 분류한 뒤 수정하세요 (docs/04-agent-workflow.md 4절)"; fi' EXIT

step() { STEP="$1"; echo; echo "━━ $1"; }

step "문구 규칙 (AGENTS.md)"
(cd "$ROOT" && { python3 scripts/text/plain_text.py repo 2>/dev/null || python scripts/text/plain_text.py repo; })

step "백엔드: 단위 + 아키텍처 + 통합 테스트 (Docker 필요)"
(cd "$ROOT/backend" && ./gradlew --no-daemon -q test integrationTest)

step "API 계약: 백엔드 OpenAPI 문서 = openapi/openapi.json"
node "$ROOT/scripts/openapi.mjs" --check

step "API 계약: openapi.json으로 만든 프론트 타입이 최신인지"
(
  cd "$ROOT/frontend"
  npx openapi-typescript ../openapi/openapi.json -o .api-check.d.ts >/dev/null
  trap 'rm -f .api-check.d.ts' EXIT
  diff -q --strip-trailing-cr .api-check.d.ts src/lib/api/schema.d.ts \
    || { echo "프론트 타입이 오래되었습니다: cd frontend && npm run gen:api"; exit 1; }
)

step "프론트: lint"
(cd "$ROOT/frontend" && npm run -s lint)

step "프론트: 타입 검사"
(cd "$ROOT/frontend" && npm run -s typecheck)

step "프론트: 테스트 + 커버리지"
(cd "$ROOT/frontend" && npm run -s test:coverage)

step "프론트: 프로덕션 빌드"
(cd "$ROOT/frontend" && npm run -s build >/dev/null)

if [[ "${1:-}" == "--e2e" ]]; then
  step "E2E"
  "$ROOT/scripts/e2e.sh"
fi

STEP=""
echo
echo " 전체 검증 통과"
