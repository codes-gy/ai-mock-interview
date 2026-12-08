# AGENTS.md

AI 모의면접 플랫폼. 채용 공고와 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 진행한 뒤 역량별 리포트를 준다.

## 먼저 읽을 문서

| 언제 | 문서 |
|------|------|
| 무엇을 만들지 | `docs/01-spec.md` (요구사항 ID `REQ-XXX-NN`, 완료 조건, 정책 값) |
| 어디에 어떻게 | `docs/02-architecture.md` (모듈 경계, 의존 규칙, API, 데이터 모델) |
| 어떻게 테스트할지 | `docs/03-testing.md` |
| 작업 절차, 실패 처리, 인계 | `docs/04-agent-workflow.md` |
| 이미 내린 결정 | `docs/06-decisions.md` (임의로 뒤집지 않는다) |
| 화면을 만들거나 고칠 때 | `frontend/DESIGN.md` (디자인 시스템 SEED, 쓸 값과 부품, 금지, 캡처 확인) |

## 구조

- `backend/` Kotlin + Spring Boot, PostgreSQL(Flyway). 패키지 하나가 기획서 모듈 하나이고, 각 패키지는 `api / application / domain / infra`로 나눈다
- `frontend/` Next.js(App Router) + TypeScript. 화면은 `src/features/<모듈>`, API 타입은 `src/lib/api`(생성된 파일이라 직접 고치지 않는다)
- `e2e/` Playwright, `load/` k6, `scripts/` 검증 스크립트

## 명령

명령이 바뀌면 이 표와 `docs/03-testing.md` 8장을 함께 고친다. 필요 환경은 JDK 17, Node 24.15 이상, 실행 중인 Docker다.

| 목적 | 명령 |
|------|------|
| 전체 검증 (완료 조건) | `scripts/verify.sh` (E2E까지 하려면 `scripts/verify.sh --e2e`) |
| 백엔드 단위 + 아키텍처 | `cd backend && ./gradlew test` |
| 백엔드 통합 (Docker 필요) | `cd backend && ./gradlew integrationTest` |
| 프론트 테스트 | `cd frontend && npm test` |
| 프론트 lint, 타입 검사 | `cd frontend && npm run lint && npm run typecheck` |
| API를 바꾼 뒤 | `cd backend && ./gradlew integrationTest`, 이어서 `node scripts/openapi.mjs --update`, 마지막으로 `cd frontend && npm run gen:api`를 실행하고 세 결과를 함께 커밋 |
| E2E | `scripts/e2e.sh` (로그는 `e2e/.logs/`. 작업 폴더마다 compose 프로젝트와 DB, 백엔드, 프론트 포트를 따로 정해서 여러 작업 폴더에서 동시에 돌려도 된다. 직접 정하려면 `E2E_DB_PORT`, `E2E_BACKEND_PORT`, `E2E_FRONTEND_PORT`, `E2E_COMPOSE_PROJECT`) |
| 로컬 DB만 띄우기 | `docker compose up -d --wait db` (포트 5433) |
| 서비스 전체를 로컬에서 직접 써 보기 | `scripts/run-local.sh` (가짜 AI), `scripts/run-local.sh --real` (실제 Claude, `.env`나 환경변수에 `ANTHROPIC_API_KEY` 필요, `.env.example` 참고), `--reset`으로 DB 초기화 |
| 변이 테스트 | `cd backend && ./gradlew pitest` (Windows는 영문 경로 작업 폴더에서, docs/03-testing.md 11.2절) |
| 부하 테스트 | `KEEP_UP=1 scripts/e2e.sh` 후 `scripts/load.sh http://localhost:<백엔드 포트>` |
| 요구사항-테스트 대응표 | `python scripts/traceability.py` (결과 `docs/08-traceability.md`) |
| 예시 이력서와 테스트용 PDF 다시 만들기 | `python scripts/fixtures/make_resume_pdfs.py` (Edge 또는 Chrome 필요. 백엔드 테스트용 한글 글꼴까지 다시 만들려면 `--font`, fonttools와 brotli 필요) |
| 화면 글꼴 다시 만들기 | `python scripts/fonts/subset_pretendard.py` (fonttools, brotli 필요. 화면에 새 한글을 많이 넣었을 때만) |
| 문구 검사 | `python scripts/text/plain_text.py repo` (저장소 전체), `python scripts/text/plain_text.py check <파일...>` (파일 지정) |
| CI 실패 로그 | `gh run view <run-id> --log-failed` |

프론트엔드(Next.js 16.5)는 학습 데이터와 API가 다를 수 있다. 작업 전에 `frontend/AGENTS.md` 지침대로 `frontend/node_modules/next/dist/docs/`를 확인한다.

## 규칙

1. 테스트를 먼저 쓴다. 완료 조건의 [정상], [실패], [경계] 항목마다 테스트를 쓰고, 실패하는 것을 확인한 뒤 구현한다.
2. 테스트 이름에 요구사항 ID를 넣는다.
   - Kotlin: `` fun `REQ-ITV-03 꼬리 질문은 질문당 최대 2회까지만 생성된다`() ``. JVM 함수 이름에는 `[ ] . : / ; < >`를 쓸 수 없어서 대괄호 없이 쓴다
   - TypeScript(Vitest, Playwright): `it('[REQ-ITV-03] 꼬리 질문은 ...')`
   - 요구사항과 무관한 기술 테스트는 Kotlin `TECH`, TS `[TECH]`로 시작한다
3. 비즈니스 규칙은 백엔드에만 둔다. 프론트의 입력 검증은 사용자 경험을 위한 것이고 서버가 다시 검증한다.
4. LLM은 `LlmGateway`로만 호출한다. 마스킹과 인젝션 방어를 우회하는 경로를 만들지 않는다.
5. 현재 시각은 주입된 `Clock`으로만 얻는다. `LocalDateTime.now()` 같은 직접 호출은 쓰지 않는다.
6. `domain` 패키지는 Spring에 의존하지 않는다.
7. 정책 값(기획서 7장)은 설정 한 곳에 모은다. 코드 곳곳에 숫자를 흩어 놓지 않는다.
8. 오류 응답은 Problem Details 형식과 `docs/02-architecture.md` 3.5절의 `code` 값을 쓴다.
9. 마이그레이션 파일 이름은 `V<yyyyMMdd_HHmm>__<설명>.sql`이다. 병합된 마이그레이션은 고치지 않는다.
10. 비밀 값과 실제 개인정보를 코드, 테스트, 로그, PR에 넣지 않는다. 테스트의 개인정보는 형식만 맞춘 가짜 값을 쓴다.

## 문구 규칙

커밋 제목과 본문, PR과 Issue의 제목과 본문, 코멘트, 문서, 코드 주석, 테스트 이름, 화면 문구에 모두 적용한다.

1. 가운뎃점(U+00B7)을 쓰지 않는다. 쉼표나 "와/과", "및"으로 쓴다.
2. 긴 대시(U+2014)와 화살표(U+2192)를 쓰지 않는다. 쉼표, 괄호, "후", "에서" 같은 말로 쓴다.
3. 이모지를 쓰지 않는다. 완료 조건은 [정상], [실패], [경계]로 표기한다.
4. 커밋에 `Co-Authored-By` 줄을, PR 본문에 "Generated with Claude Code" 줄을 붙이지 않는다.
5. 굵은 글씨를 남발하지 않는다. 상투적인 표현 없이 사람이 쓴 것처럼 담백하게 쓴다.

새로 쓰거나 고친 파일은 커밋 전에 `python scripts/text/plain_text.py check <파일...>`로 확인한다. `scripts/verify.sh`와 CI(frontend 잡)도 저장소 전체와 PR 제목, 커밋 메시지를 검사하고, 위반이 있으면 병합이 막힌다. 이미 적용된 DB 마이그레이션은 Flyway 체크섬 때문에 고치지 않으므로 검사에서 뺀다.

## 실패했을 때

1. 실패 로그에서 테스트 이름, 기대값, 실제값을 읽는다.
2. 원인을 구현 결함, 테스트 결함, 환경, 불안정한 테스트, 기획 모호 중 하나로 분류한다.
3. 고친 뒤 실패했던 테스트, 같은 모듈의 테스트, `scripts/verify.sh` 순서로 다시 검증한다.
4. 같은 실패를 3번 고쳐도 해결되지 않으면 멈추고 인계한다.

다음은 하지 않는다. 실패하는 테스트를 지우거나 건너뛰게(`@Disabled`, `.skip`) 하는 것, 단언을 약하게 바꾸는 것, 기획서 근거 없이 기대값을 바꾸는 것, 다시 실행해서 우연히 통과시키는 것.

## 완료 조건

- Issue의 완료 조건이 모두 테스트로 검증되어 있다
- `scripts/verify.sh`가 로컬에서 통과한다
- PR의 필수 CI 검사(backend, frontend, contract, e2e)가 모두 통과한다
- PR 템플릿(관련 Issue, 요구사항 ID, 검증 결과, 테스트 변경 이유)을 채웠다

## 사람에게 넘기는 조건

같은 실패를 3번 고쳐도 해결되지 않을 때, 기획서가 모호하거나 서로 충돌할 때, 테스트 기대값을 바꿔야 할 때, ADR과 다른 결정이 필요할 때, 파괴적인 DB 변경이 필요할 때, 보안이나 개인정보 정책을 바꿔야 할 때, 비밀 값이나 외부 서비스 설정이 필요할 때, 비용이 발생할 때.

이 경우 Issue에 `needs-human` 라벨을 달고 `docs/04-agent-workflow.md` 6절의 인계 양식으로 코멘트를 남긴 뒤 멈춘다.

## 작업 시작과 끝

- 시작: Issue에 `agent:in-progress` 라벨이 있으면 맡지 않는다. 없으면 라벨을 달고 `feat/<이슈번호>-<요약>` 브랜치에서 작업한다.
- 끝: PR 본문에 `Closes #<이슈번호>`를 적는다. 실제 결함을 발견해서 고쳤다면 `docs/05-dev-log.md`에 사례를 추가한다.
