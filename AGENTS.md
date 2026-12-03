# AGENTS.md

AI 모의면접 플랫폼. 채용 공고와 이력서로 맞춤 질문을 만들고, 꼬리 질문까지 이어지는 면접을 진행한 뒤 역량별 리포트를 준다.

## 먼저 읽을 문서

| 언제 | 문서 |
|------|------|
| 무엇을 만들지 | `docs/01-spec.md` — 요구사항 ID(`REQ-XXX-NN`)와 완료 조건, 정책 값 |
| 어디에 어떻게 | `docs/02-architecture.md` — 모듈 경계, 의존 규칙, API, 데이터 모델 |
| 어떻게 테스트할지 | `docs/03-testing.md` |
| 작업 절차, 실패 처리, 인계 | `docs/04-agent-workflow.md` |
| 이미 내린 결정 | `docs/06-decisions.md` — 임의로 뒤집지 않는다 |

## 구조

- `backend/` Kotlin + Spring Boot, PostgreSQL(Flyway). 패키지 = 기획서 모듈, 각 패키지는 `api / application / domain / infra`
- `frontend/` Next.js(App Router) + TypeScript. `src/features/<모듈>`, API 타입은 `src/lib/api`(생성됨, 직접 수정 금지)
- `e2e/` Playwright, `load/` k6, `scripts/` 검증 스크립트

## 명령

명령이 바뀌면 이 표와 `docs/03-testing.md` 8장을 함께 고친다. 필요 환경: JDK 17, Node 24.15+, Docker 실행 중.

| 목적 | 명령 |
|------|------|
| **전체 검증 (완료 조건)** | `scripts/verify.sh` (E2E까지: `scripts/verify.sh --e2e`) |
| 백엔드 단위 + 아키텍처 | `cd backend && ./gradlew test` |
| 백엔드 통합 (Docker 필요) | `cd backend && ./gradlew integrationTest` |
| 프론트 테스트 | `cd frontend && npm test` |
| 프론트 lint·타입 | `cd frontend && npm run lint && npm run typecheck` |
| API를 바꾼 뒤 | `cd backend && ./gradlew integrationTest` → `node scripts/openapi.mjs --update` → `cd frontend && npm run gen:api` → 셋 다 커밋 |
| E2E | `scripts/e2e.sh` (로그: `e2e/.logs/`, 포트 충돌 시 `E2E_FRONTEND_PORT=3100 E2E_BACKEND_PORT=8180`) |
| 로컬 DB만 띄우기 | `docker compose up -d --wait db` (포트 5433) |
| CI 실패 로그 | `gh run view <run-id> --log-failed` |

프론트엔드(Next.js 16.5)는 학습 데이터와 API가 다를 수 있다. 작업 전에 `frontend/AGENTS.md`의 지침대로 `frontend/node_modules/next/dist/docs/`를 확인한다.

## 규칙

1. **테스트 먼저.** 완료 조건의 정상(✅)·실패(❌)·경계값(📏)마다 테스트를 쓰고, 실패하는 것을 확인한 뒤 구현한다.
2. **테스트 이름에 요구사항 ID**
   - Kotlin: `` fun `REQ-ITV-03 꼬리 질문은 질문당 최대 2회까지만 생성된다`() `` — JVM 함수 이름에는 `[ ] . : / ; < >`를 쓸 수 없으므로 대괄호 없이 쓴다
   - TypeScript(Vitest, Playwright): `it('[REQ-ITV-03] 꼬리 질문은 …')`
   - 요구사항과 무관한 기술 테스트는 `TECH`(Kotlin) / `[TECH]`(TS)
3. **비즈니스 규칙은 백엔드에만.** 프론트의 입력 검증은 사용자 경험용이며 서버가 다시 검증한다.
4. **LLM은 `LlmGateway`로만 호출한다.** 마스킹과 인젝션 방어를 우회하는 경로를 만들지 않는다.
5. **현재 시각은 주입된 `Clock`으로만.** `LocalDateTime.now()` 등 직접 호출 금지.
6. **`domain` 패키지는 Spring에 의존하지 않는다.**
7. **정책 값(기획서 7장)은 설정 한 곳에 모은다.** 코드에 숫자를 흩어 놓지 않는다.
8. 오류 응답은 Problem Details 형식과 `docs/02-architecture.md` 3.5절의 `code` 값을 쓴다.
9. 마이그레이션 파일 이름은 `V<yyyyMMdd_HHmm>__<설명>.sql`. 병합된 마이그레이션은 고치지 않는다.
10. 비밀 값, 실제 개인정보를 코드·테스트·로그·PR에 넣지 않는다. 테스트의 개인정보는 형식만 맞춘 가짜 값.

## 실패했을 때

1. 실패 로그에서 테스트 이름, 기대값, 실제값을 읽는다.
2. 원인을 분류한다: 구현 결함 / 테스트 결함 / 환경 / 불안정한 테스트 / 기획 모호.
3. 고친 뒤 실패한 테스트 → 모듈 테스트 → `scripts/verify.sh` 순서로 재검증한다.
4. **같은 실패에 3번 시도해도 해결되지 않으면 멈추고 인계한다.**

**절대 하지 않는다**: 실패하는 테스트 삭제·건너뛰기(`@Disabled`, `.skip`), 단언 약화, 기획서 근거 없는 기대값 변경, 재실행으로 우연히 통과시키기.

## 완료 조건

- Issue의 완료 조건이 모두 테스트로 검증됨
- `scripts/verify.sh` 로컬 통과
- PR 필수 CI 검사(backend, frontend, contract, e2e) 모두 통과
- PR 템플릿 작성 완료 (관련 Issue, 요구사항 ID, 검증 결과, 테스트 변경 이유)

## 사람에게 넘기는 조건

같은 실패 3회, 기획서 모호·충돌, 테스트 기대값 변경 필요, ADR과 다른 결정 필요, 파괴적 DB 변경, 보안·개인정보 정책 변경, 비밀 값·외부 서비스 설정 필요, 비용 발생.

→ Issue에 `needs-human` 라벨을 달고 `docs/04-agent-workflow.md` 6절의 인계 양식으로 코멘트를 남긴 뒤 멈춘다.

## 작업 시작과 끝

- 시작: Issue에 `agent:in-progress` 라벨이 있으면 맡지 않는다. 없으면 라벨을 달고 `feat/<이슈번호>-<요약>` 브랜치에서 작업한다.
- 끝: PR에 `Closes #<이슈번호>`. 실제 결함을 발견·수정했다면 `docs/05-dev-log.md`에 사례를 추가한다.
