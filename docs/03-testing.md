# 테스트 전략

| 항목 | 내용 |
|------|------|
| 문서 버전 | v0.1 (전략): 결과, 대응표, 커버리지는 개발 중에 채운다 |
| 작성일 | 2026-12-04 |
| 관련 문서 | [기획서](01-spec.md), [아키텍처 설계서](02-architecture.md), [에이전트 작업 방식](04-agent-workflow.md) |

---

## 1. 원칙

1. 결함을 잡는 테스트를 쓴다. 테스트 개수나 커버리지 숫자가 목표가 아니다. "이 테스트는 어떤 잘못된 구현을 잡아내는가?"에 답할 수 없는 테스트는 쓰지 않는다.
2. 요구사항마다 정상, 실패, 경계값을 따로 검증한다. 기획서의 [정상] [실패] [경계] 항목 하나가 테스트 하나 이상과 대응한다.
3. 테스트 이름에 요구사항 ID를 넣는다. 대응표를 자동으로 만들 수 있게 한다.
4. 테스트는 서로 독립적이다. 실행 순서와 다른 테스트의 데이터에 영향받지 않는다.
5. 결정적으로 동작한다. 실제 시간, 실제 LLM, 무작위 값에 의존하지 않는다. (속성 기반 테스트는 시드를 기록한다)
6. 테스트를 약하게 만들어 통과시키지 않는다. 실패한 테스트를 지우거나 건너뛰거나 기대값을 바꾸려면 기획서 근거와 함께 사람의 승인을 받는다. ([에이전트 작업 방식](04-agent-workflow.md) 참고)

## 2. 테스트 이름 규칙

```kotlin
// 백엔드 (JUnit + Kotest assertions)
// JVM 함수 이름에는 [ ] . : / ; < > 를 쓸 수 없어 대괄호 없이 ID로 시작한다
@Test fun `REQ-ITV-03 꼬리 질문은 질문당 최대 2회까지만 생성된다`()
```

```ts
// 프론트엔드 (Vitest), E2E (Playwright)
it('[REQ-JD-01] 공고 본문이 50자 미만이면 제출 버튼 아래에 오류를 보여 준다', ...)
test('[S1] 가입부터 리포트 확인까지', ...)
```

- 한 테스트가 여러 요구사항을 검증하면 ID를 모두 적는다: Kotlin `REQ-ITV-01 REQ-CRD-03 …`, TS `[REQ-ITV-01][REQ-CRD-03] …`
- 요구사항과 무관한 기술 테스트(예: 설정 변환)는 Kotlin `TECH …`, TS `[TECH] …`로 시작한다.
- 대응표 생성 스크립트는 두 형식 모두에서 `REQ-[A-Z]+-[0-9]+` 패턴을 찾는다.

## 3. 테스트 계층

| 계층 | 도구 | 대상 | 실행 환경 |
|------|------|------|-----------|
| 백엔드 단위 | JUnit 5, Kotest assertions, MockK | `domain` 패키지의 순수 로직: 상태 머신, 점수, 등급 계산, 마스킹, 인젝션 탐지, 답변 지표, 이용권 정책, 보관 기한 계산 | 메모리 (수 초) |
| 백엔드 속성 기반 | Kotest property testing | 이용권 원장 불변식, 마스킹 후 개인정보 패턴이 남지 않음, 답변 지표의 결정성 | 메모리 |
| 백엔드 통합 | Spring Boot Test, MockMvc, Testcontainers(PostgreSQL) | API에서 서비스, DB까지 이어지는 전체 흐름, 제약 조건, 트랜잭션, 권한, 오류 응답 형식 | 실제 PostgreSQL, 가짜 LLM, 고정 Clock |
| 동시성 | 통합 테스트 + `ExecutorService`, `CountDownLatch` | 이용권 동시 차감, 동시 면접 시작, 답변 동시 제출, 결제 승인 재전송 | 실제 PostgreSQL |
| 아키텍처 | ArchUnit | 의존 방향, LLM 게이트웨이 단일 입구, `now()` 직접 호출 금지 | 메모리 |
| 계약 | OpenAPI 스냅샷 비교, LLM 출력 스키마 테스트 | 백엔드-프론트 API 일치, LLM 응답 형식 변화 탐지 | CI |
| 프론트 컴포넌트 | Vitest, React Testing Library, user-event, MSW | 사용자 행동, 입력 검증, 화면 상태(로딩, 빈, 오류, 성공), API 연동과 오류 코드 처리 | jsdom |
| E2E | Playwright (Chromium) | 시나리오 S1–S6을 실제 Next.js + Spring + PostgreSQL로 검증 | docker compose, 가짜 LLM |
| 변이 | PIT (백엔드 `domain`) | 테스트가 실제로 결함을 잡는지 측정 | 로컬, CI(수동 실행) |
| 부하 | k6 | 면접 시작 몰림 상황에서 이용권 정합성과 응답 시간 | 로컬 docker compose |

## 4. 모듈별 핵심 검증 항목

| 모듈 | 반드시 잡아야 할 결함 | 계층 |
|------|----------------------|------|
| ITV 면접 세션 | 허용되지 않은 상태 전이, 꼬리 질문 3회 생성, 제한 시간 정각 처리 오류, 답변 이중 처리 | 단위, 통합, 동시성 |
| EVAL 평가 | 등급 경계(90, 75, 60, 40) 오류, 가중치 합 0 처리, 범위 밖 점수 수용 | 단위, 변이 |
| LLM 안정성 | 4xx 재시도, 재시도 횟수 초과, 스키마 실패 시 무한 재요청, 실패 후 환불 누락 | 단위, 통합 |
| PII 마스킹 | 전화번호 형식 누락, 연도, 금액 오탐, 마스킹 우회 경로 | 단위, 속성, 아키텍처, 변이 |
| INJ 인젝션 | 공격 문장 미탐지, 정상 문장 오탐, 전 항목 만점 통과, 프롬프트 유출 | 단위(공격, 정상 문장 세트), 통합 |
| CRD 이용권 | 음수 잔액, 이중 차감, 이중 환불, 결제 재전송 시 이중 충전, 원장과 잔액 불일치 | 속성, 동시성, 통합 |
| RES 이력서 | 크기, 길이 경계, 이미지 PDF 처리, 질문 배분 비율(40% 올림) | 단위, 통합 |
| ANA 답변 지표 | 습관어 부분 일치 오탐("사실상", "음식"), STAR 판정 오류 | 단위, 변이 |
| RET 파기 | 30일 경계 오류, 탈퇴 후 데이터 잔존, 파기 작업 재실행 시 오류 | 통합(고정 Clock) |
| SHR 공유 | 만료 경계, 취소 후 열람, 원본 이력서 노출 | 통합, E2E |
| AUTH 권한 | 타인 리소스 접근(404 대신 200), 일반 사용자의 운영자 API 접근 | 통합 |

## 5. 테스트 데이터 관리

| 대상 | 방법 |
|------|------|
| 백엔드 통합 | Testcontainers PostgreSQL 컨테이너 1개를 공유하고, 각 테스트 전에 모든 테이블을 비운다. 동시성 테스트는 트랜잭션 롤백 방식으로 격리할 수 없기 때문이다 |
| 테스트 데이터 생성 | 모듈별 픽스처 빌더(`aUser()`, `anInterview().inProgress()`)로 테스트마다 필요한 데이터만 만든다. 공유 시드 데이터에 의존하지 않는다 |
| 시간 | `MutableClock`으로 고정하고 테스트 안에서 이동시킨다 |
| LLM | `FakeLlmClient` 시나리오: `default`, `timeout`, `server-error`, `malformed-json`, `out-of-range-score`, `all-perfect-score`, `prompt-leak`, `empty-experiences`, `decorated-text`(AI 문장에 가운뎃점, 긴 대시, 화살표, 이모지를 섞음, #87). 바꾸는 방법: 단위 테스트는 `FakeLlmClient`를 직접 생성, 통합 테스트는 빈을 주입받아 `fake.useScenario(FakeLlmScenario.TIMEOUT, times = 1)`, `fake.reset()`(`@AfterEach`), E2E는 `PUT /api/test-support/llm/scenario` `{"scenario":"server-error","times":1}` / `DELETE`로 되돌림(`scripts/e2e.sh`가 `LLM_FAKE_CONTROL_ENABLED=true`로 띄움), 실행 전체는 `LLM_FAKE_SCENARIO`. 가짜 LLM이 받은 요청은 `fake.receivedRequests()`로 확인한다 (마스킹 우회 검증) |
| 결제 | 가짜 결제 대행사(`FakePaymentGateway`) 시나리오 `approve`(기본), `decline`, `timeout`. 통합 테스트는 빈을 주입받아 `useScenario(FakePaymentScenario.DECLINE, times = 1)`, `reset()`(`@AfterEach`), E2E는 `PUT /api/test-support/payment/scenario` `{"scenario":"decline","times":1}` / `DELETE`(`scripts/e2e.sh`가 `PAYMENT_FAKE_CONTROL_ENABLED=true`로 띄움). `calls()`로 같은 키 재전송이 결제를 다시 부르지 않았는지 확인한다 |
| 공격, 정상 문장 세트 | `backend/src/test/resources/injection/attacks.txt`, `benign.txt`, 문장을 추가하면 자동으로 테스트가 늘어난다 |
| 개인정보 샘플 | 실제 개인정보는 사용하지 않는다. 형식만 맞춘 가짜 값만 쓴다 |
| 프론트 | MSW 핸들러를 테스트마다 덮어써서 오류 응답을 재현한다 |
| E2E | 테스트마다 고유한 이메일(`e2e+<uuid>@example.test`)로 새 사용자를 만든다. 테스트 간 공유 계정 없음 |
| 로컬 개발 데이터 | 데모 계정은 백엔드가 시작할 때 없으면 만든다(`DEMO_ACCOUNT_ENABLED`, local 프로필은 켜짐). 시드 스크립트는 두지 않았다. 초기화는 `docker compose down -v` 후 다시 띄우면 Flyway가 처음부터 적용한다 |

## 6. 결함 주입 계획

테스트가 실제로 결함을 잡는다는 것을 보여 주기 위해, 아래 결함을 일부러 넣은 PR을 만들고 CI가 실패해 병합이 막히는 과정을 기록한다. 결과는 [개발 기록](05-dev-log.md)에 남긴다.

| ID | 주입할 결함 | 잡아야 할 테스트 | 기대 결과 |
|----|-------------|------------------|-----------|
| FI-1 | 이용권 차감에서 행 잠금 제거 | `[REQ-CRD-03]` 동시성 테스트 | 동시 시작 2건이 모두 성공 (테스트 실패) |
| FI-2 | 꼬리 질문 상한 비교 `<`를 `<=`로 변경 | `[REQ-ITV-03]` 경계값 테스트 | 꼬리 질문 3회 생성 (테스트 실패) |
| FI-3 | 채점 파서가 `"4점"` 문자열을 숫자로 받아들임 | `[REQ-EVAL-01]` 스키마 계약 테스트 | 범위, 형식 위반 통과 (테스트 실패) |
| FI-4 | 이력서 질문 생성 경로에서 마스킹 호출 누락 | `[REQ-PII-01]` 통합 테스트, ArchUnit | 가짜 LLM이 받은 요청에 전화번호 포함 (테스트 실패) |
| FI-5 | 파기 기준을 `>`에서 `>=`로 변경 (하루 일찍 삭제) | `[REQ-RET-01]` 경계값 테스트 | 29일 23시 59분 원본 삭제 (테스트 실패) |
| FI-6 | 공유 링크 만료 검사 누락 | `[REQ-SHR-03]` 통합 테스트 | 만료 후 200 응답 (테스트 실패) |

결함 주입 PR은 병합하지 않고 닫는다. 변이 테스트(PIT)는 같은 일을 자동으로 수백 번 반복하는 것이므로, 살아남은 변이를 근거로 테스트를 보강한다.

## 7. 커버리지 측정

| 대상 | 도구 | 측정 범위 | 제외 범위와 사유 |
|------|------|-----------|------------------|
| 백엔드 | JaCoCo (단위 + 통합 합산) | `backend/src/main/kotlin` | 설정 클래스, DTO, `main` 함수 (로직이 없음) |
| 프론트 | Vitest v8 coverage | `frontend/src` | `src/lib/api`(생성된 코드), `src/seed-design`(복사해 온 SEED 부품, 이 저장소에서 쓰지 않은 코드), `src/app/**/layout.tsx`, Next.js 설정 파일 |
| 변이 점수 | PIT | 백엔드 `domain` 패키지 (단위 테스트만) | 그 외 계층은 실행 시간이 길어 제외. 결과는 11.2절 |

최소 커버리지는 강제하지 않는다. 대신 CI 요약에 수치를 남기고, 측정값과 해석을 README에 정리한다.

## 8. 실행 명령

명령이 바뀌면 이 표와 README, AGENTS.md를 함께 고친다.

| 목적 | 명령 |
|------|------|
| 전체 검증 | `scripts/verify.sh`: 백엔드(단위, 아키텍처, 통합), API 계약, 프론트(lint, 타입, 테스트, 빌드)를 모두 검사한다. 에이전트의 완료 조건 |
| 전체 검증 + E2E | `scripts/verify.sh --e2e` |
| 백엔드 단위 + 아키텍처 | `cd backend && ./gradlew test` |
| 백엔드 통합 (Docker 필요) | `cd backend && ./gradlew integrationTest` |
| 백엔드 커버리지 | `test`, `integrationTest` 실행 시 자동 생성 (`backend/build/reports/jacoco/test/html/index.html`) |
| 프론트 테스트 | `cd frontend && npm test` |
| 프론트 커버리지 | `cd frontend && npm run test:coverage` (결과: `frontend/coverage/index.html`) |
| API 계약 검사 | `node scripts/openapi.mjs --check` (백엔드 통합 테스트가 만든 문서와 비교) |
| 문구 규칙 검사 | `python scripts/text/plain_text.py repo` (AGENTS.md 문구 규칙) |
| API 문서, 프론트 타입 갱신 | `node scripts/openapi.mjs --update && (cd frontend && npm run gen:api)` |
| E2E | `scripts/e2e.sh`: PostgreSQL(docker compose) + Spring + Next.js를 띄우고 Playwright 실행. `KEEP_UP=1`이면 실행 후 서버를 남김. 작업 폴더 경로의 해시로 compose 프로젝트 이름(`ai-mock-interview-e2e-<해시>`)과 포트(DB 25400, 백엔드 18000, 프론트 13000에 0부터 99 사이의 슬롯을 더한 값)를 정해 여러 작업 폴더에서 동시에 실행해도 서로 영향이 없다. CI는 예전 값(`ai-mock-interview`, 5433, 8080, 3000)을 쓴다. 포트가 이미 쓰이고 있으면 어느 포트인지 알리고 바로 실패하며 `E2E_DB_PORT`, `E2E_BACKEND_PORT`, `E2E_FRONTEND_PORT`, `E2E_COMPOSE_PROJECT`로 바꿀 수 있다. 액세스 토큰 만료는 `E2E_ACCESS_TOKEN_TTL`(기본 `5s`)로 짧게 두어 자동 갱신을 검증한다 |
| 백엔드 변이 | `cd backend && ./gradlew pitest` (domain 패키지, 단위 테스트만, 약 2분 30초). 결과: `backend/build/reports/pitest/index.html`. Windows에서 경로에 한글이 있으면 동작하지 않으므로(11장) 영문 경로의 작업 폴더에서 실행한다: `git worktree add C:/work/pit HEAD`. CI에서는 수동 워크플로 `gh workflow run mutation.yml` |
| 부하 | `KEEP_UP=1 scripts/e2e.sh`로 서버를 띄운 뒤 `scripts/load.sh http://localhost:<백엔드 포트>` (k6가 없으면 Docker 이미지 `grafana/k6`로 실행). `VUS`, `PARALLEL`, `P95_MS`로 조절 |
| 요구사항-테스트 대응표 | `python scripts/traceability.py` (결과: `docs/08-traceability.md`), 최신인지 확인만: `--check` |
| 예시 이력서와 테스트용 PDF 다시 만들기 | `python scripts/fixtures/make_resume_pdfs.py` (Edge 또는 Chrome 필요. 백엔드 테스트용 한글 글꼴까지 다시 만들려면 `--font`, fonttools와 brotli 필요) |
| 화면 글꼴 다시 만들기 | `python scripts/fonts/subset_pretendard.py` (fonttools, brotli 필요. 화면에 새 한글을 많이 넣었을 때만) |

## 9. CI와 병합 차단

| 필수 검사 | 내용 |
|-----------|------|
| `backend` | 컴파일, 단위, 아키텍처, 통합 테스트, 커버리지 리포트. 단위 테스트가 실패해도 컴파일이 성공했으면 통합 테스트까지 실행해 실패를 한 번에 보여 준다 |
| `frontend` | 문구 규칙(저장소 파일, PR 제목, 커밋 메시지), lint, 타입 검사, 테스트, 커버리지, 빌드 |
| `contract` | OpenAPI 스냅샷 비교, 생성 타입으로 프론트 컴파일 (backend가 만든 OpenAPI 문서가 필요해 backend 뒤에 돈다) |
| `e2e` | docker compose 전체 실행 후 Playwright 시나리오 |

`main` 브랜치 보호 규칙에서 위 4개를 필수로 지정해 하나라도 실패하면 병합할 수 없게 한다. 문구 규칙은 다른 잡에 의존하지 않는 `frontend` 잡에서 검사하므로 백엔드가 실패해도 돈다(결함 주입 실험에서 `contract`가 건너뛰어져 문구 검사가 빠지는 것을 보고 옮겼다, #64). 실패 시 Playwright 추적 파일, 테스트 리포트, 커버리지 리포트를 CI 산출물로 올린다.

## 10. 미검증 영역 (예상)

| 영역 | 이유 | 보완 |
|------|------|------|
| 실제 LLM 응답 품질 | 결과가 비결정적이고 비용이 든다 | 스키마, 출력 검증으로 형식만 보장, 수동 점검 기록 |
| 브라우저 실제 음성 인식 (Issue #21) | 말을 텍스트로 바꾼 결과는 브라우저와 음성 인식 서비스에 달려 있고, Playwright의 Chromium에는 인식 서비스가 없다. 헤드리스 Chromium은 가짜 마이크의 권한 요청을 거부하게 만들 수 없다(`--deny-permission-prompts`도 적용되지 않음). 질문 읽어 주기의 실제 소리도 자동으로 확인할 수 없다 | 인식 결과, 권한 거부, 미지원, 인식 실패, 읽어 주기는 가짜 엔진으로 프론트 테스트(`Voice.test.tsx`). E2E S6(`voice.spec.ts`)은 가짜 미디어 장치로 미지원, 인식 실패(실제 Chromium), 권한 거부(브라우저가 돌려주는 `NotAllowedError`를 흉내 냄)에서 텍스트로 바뀌는 흐름을 확인한다. 실제 말소리 인식은 배포 후 Chrome에서 수동 점검 |
| Vercel, Heroku 운영 환경 고유 동작 | 로컬에서 재현할 수 없다 | 배포 후 스모크 테스트 |
| Chromium 외 브라우저 | 기간 제약 | 알려진 제한 사항에 기록 |
| 이력서 속 제3자 이름 마스킹 | 패턴으로 판별할 수 없다 | 알려진 제한 사항에 기록 |

## 11. 결과 기록 (개발 중 채움)

### 11.1 요구사항-테스트 대응표

[요구사항과 테스트 대응표](08-traceability.md)를 `python scripts/traceability.py`로 테스트 이름에서 만든다. 2026-12-04 main `ec48107` 기준 요구사항 75개 모두에 테스트가 있었고, 사용자 요청으로 REQ-CRD-06, 07(Issue #83)을 더한 뒤에도 77개 모두에 테스트가 있다. AI 생성 문장의 문구 규칙 REQ-LLM-07(Issue #87)을 더해 78개, 이력서 원본 보기 REQ-RES-05(ADR-016)를 더해 79개, 알림 REQ-NTF-01~03과 면접 결과 화면 REQ-GRW-03을 더해 83개, 배포 전 보완으로 REQ-LLM-08과 REQ-AUTH-06을 더해 85개다. 구현된 모듈인데 테스트가 없는 요구사항과 기획서에 없는 REQ-ID를 쓴 테스트는 0개다. (처음 기록한 시점에는 75개 중 39개였다.)

### 11.2 변이 테스트 (PIT)

| 항목 | 값 |
|------|-----|
| 도구 | PIT 1.30.2, Gradle 플러그인 `info.solidsoft.pitest` 1.19.0, `pitest-junit5-plugin` 1.2.3 (JUnit 6.1, Kotlin 2.4에서 동작 확인) |
| 대상 | `com.mockinterview.*.domain.*` (단위 테스트만, `integration` 태그 제외), 변이 524개 |
| 실행 시간 | 약 2분 30초 (로컬, 스레드 4개) |

| 시점 | 제거(KILLED) | 생존(SURVIVED) | 테스트 없음(NO_COVERAGE) | 변이 점수 | 테스트 강도(도달한 변이 중 제거) |
|------|---:|---:|---:|---:|---:|
| 보강 전 | 277 | 65 | 182 | 52.9% | 81.0% |
| 보강 후 | 286 | 57 | 181 | 54.6% | 83.4% |
| #50 보강 전 (main `82e4ce1`, 변이 783개) | 391 | 102 | 290 | 49.9% | 79.3% |
| #50 보강 후 | 400 | 96 | 287 | 51.1% | 80.6% |

변이 수가 524개에서 783개로 는 것은 그 사이 평가(`ScoreCalculator`, `Evaluation`), 답변 분석(`AnswerAnalyzer`), 면접 엔티티 같은 domain 코드가 늘었기 때문이다. #50 측정은 CI의 mutation 워크플로로 했다(보강 전 [47315854972](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315854972), 보강 후 [47316901026](https://github.com/codes-gy/ai-mock-interview/actions/runs/47316901026)). 제거 수에는 시간 초과(TIMED_OUT) 1개를 포함한다.

살아남은 변이 분석

| 위치 | 내용 | 판단 |
|------|------|------|
| `PiiMasker.maskName` 한글 이름 판정(`'가'..'힣'`) | 경계와 조건 제거 변이 5개가 살아남음. 이름이 다른 한글 단어 속에 있을 때 가리지 않는다는 테스트가 없었다 | 테스트 보강: "고민수" 속 "민수", '가'로 시작하는 이름. PiiMasker 44%에서 69% |
| `InjectionDetector.sentenceAround` | 문장 시작을 앞으로 찾는 반복과 줄 끝 공백 처리 변이가 살아남음. 공격이 문장 맨 앞에 있는 경우만 테스트했다 | 테스트 보강: 문장 중간에서 시작한 공격, 줄바꿈 앞 공백. InjectionDetector 67%에서 74% |
| `OutputGuardRules.scoreViolation` | 8개 생존. 대부분 `all {}`, `count {}`처럼 인라인된 표준 라이브러리 코드와 빈 목록 조기 반환(결과가 같음) | 동등 변이. 보강하지 않음 |
| `InterviewRules` | 생존 13개와 테스트 없음 3개. 생성자의 설정 값 검증 경계와 조건 제거 5개, `answerLengthMessage` 문구 1개, 아무도 읽지 않던 정책 값 getter 3개, Kotlin 널 검사 호출 제거 7개 | #50에서 보강: 꼬리 질문 상한 0 허용과 -1 거부, 답변 최대 길이 1 허용과 0 거부, 하루 상한 1 허용과 0 거부, 안내 문구에 정책 값이 들어가는지, 기본 정책 값이 기획서 7장과 같은지(`InterviewPropertiesTest`). 9개를 잡았고 남은 7개는 Java 메서드(`Instant.plus`, `ZonedDateTime` 등) 반환값에 Kotlin이 넣는 널 검사를 지우는 동등 변이다 |
| `PiiMasker.maskAll` 반복 횟수 | 반복을 한 번 더 돌거나 덜 돌아도 결과가 같음 | 동등 변이 |
| 엔티티(`Interview`, `Answer`, `Question`, `User`, `CreditLedgerEntry` 등) | NO_COVERAGE 181개의 대부분. 통합 테스트로만 검증되는 JPA 엔티티라 PIT 범위(단위 테스트)에서 보이지 않는다 | 의도된 범위 밖 |

알려진 제한: Windows에서 작업 폴더 경로에 ASCII가 아닌 글자(이 저장소의 `공모전` 폴더)가 있으면 PIT 하위 JVM이 테스트 클래스를 불러오지 못해(`ClassNotFoundException`) 모든 변이가 NO_COVERAGE, 점수 0%로 나온다. `useClasspathJar`로도 해결되지 않았다. 잘못된 점수가 남지 않도록 `pitest` 작업은 이 경우 바로 실패하고, 빌드 캐시에서 결과를 복원하지 않는다(캐시 때문에 영문 경로에서 돌려도 이전의 잘못된 결과가 나온 일이 있었다). 영문 경로의 작업 폴더나 CI(Linux)에서 실행한다.

### 11.3 부하와 동시성 (k6)

시나리오 `load/interview-start.js`: 사용자마다 새 테스트 계정(이용권 3개)과 분석이 끝난 공고를 준비한 뒤, 모든 사용자가 같은 순간에 면접 시작을 5번씩 동시에 보낸다. 사용자마다 시작 성공은 정확히 1건(나머지는 409, 진행 중 면접은 하나), 잔액은 음수가 아니고 원장 합계와 같으며 사용(USE) 건수가 성공 수와 같은지 확인한다. 대상은 `KEEP_UP=1 scripts/e2e.sh`로 띄운 로컬 서버(가짜 LLM, PostgreSQL 컨테이너), 실행은 Docker `grafana/k6:1.0.0`.

| 사용자 수 x 동시 요청 | 시작 요청 | 성공(202) | 409 | 그 외 | 이용권 불일치 | 면접 시작 p95 | 최대 |
|------|---:|---:|---:|---:|---:|---:|---:|
| 20 x 5 | 100 | 20 | 80 | 0 | 0 | 302ms | 357ms |
| 50 x 5 | 250 | 50 | 200 | 0 | 0 | 625ms | 894ms |

실행 뒤 DB를 직접 조회해도 지갑 105개(E2E 사용자 포함) 모두 잔액과 원장 합계가 같고, 음수 잔액과 진행 중 면접이 두 개인 사용자는 없었다. 처음 실행에서는 준비 대기(60초) 동안 E2E 설정의 짧은 액세스 토큰(5초)이 만료되어 모든 요청이 401이었다. 시나리오가 브라우저처럼 리프레시 토큰으로 갱신하도록 고쳤다(서버 결함 아님).

### 11.4 핵심 시나리오와 E2E (Issue #12)

기획서 4장 시나리오를 어떤 E2E 테스트가 검증하는지 정리한다. 테스트마다 새 사용자를 만들고, LLM과 결제 결과는 가짜 구현의 시나리오 전환(5장)으로 정한다.

| 시나리오 | 단계 | E2E 테스트 (`e2e/tests/`) | 상태 |
|----------|------|---------------------------|------|
| S1 | 가입, 공고 주소 등록, 역량 분석(SSE) | `job-postings.spec.ts` "[S1][REQ-JD-01][REQ-JD-02] 공고를 등록하면 ..." | 검증 |
| S1 | 한 사용자로 가입, 공고, 면접 시작(이용권 1개 차감), 질문과 꼬리 질문 답변, 이어하기, 완료, 리포트(역량별 점수, 등급, 총점) | `interview.spec.ts` "[S1][REQ-ITV-01]... 면접을 시작해 질문과 꼬리 질문에 답하고 완료한다" | 검증 |
| S1 | 평가 실패 후 다시 평가 | `interview.spec.ts` "[S1][REQ-EVAL-05] ..." | 검증 |
| S1 | 이력서 업로드, 경험 추출 | `resumes.spec.ts` "[S1][REQ-RES-01][REQ-RES-02] ..." | 검증 |
| S1 | 리포트의 답변 지표 | `interview.spec.ts` S1 테스트의 답변 분석 지표 확인 | 검증 |
| S3 | 공유 링크 생성, 로그인 없이 열람, 취소 후 410, 없는 링크 404 | `interview.spec.ts` "[S3][REQ-SHR-01]..." | 검증 |
| S2 | 질문 생성이 재시도 후에도 실패하면 면접 FAILED, 이용권 환불, 다시 시작 가능 | `interview.spec.ts` "[S2][REQ-LLM-04][REQ-CRD-04] ..." | 검증 |
| S2 | 면접 도중 꼬리 질문 생성이 끝내 실패하면 꼬리 질문 없이 다음 질문으로(환불 없음) | `interview.spec.ts` "[S2][REQ-ITV-03] 면접 도중 꼬리 질문 생성이 ..." | 검증 (아래 참고) |
| S4 | 공고 속 지시문 경고, 분석 정상 완료 | `job-postings.spec.ts` "[S4][REQ-INJ-02] ..." | 검증 |
| S4 | 공고와 답변 속 지시문, AI가 근거 없이 만점을 줘도 출력 검사 후 재채점으로 정상 점수(D, 26.47점) | `interview.spec.ts` "[S4][REQ-INJ-02][REQ-INJ-03] ..." | 검증 |
| S4 | 이력서 속 지시문 경고 | `resumes.spec.ts` "[S1][S4][REQ-RES-03][REQ-RES-04][REQ-INJ-02] ..." | 검증 |
| S5 | 운영자는 일별 지표를 보고 일반 사용자는 볼 수 없음 | `interview.spec.ts` "[S5][REQ-ADM-01][REQ-ADM-02][REQ-ADM-04] ..." | 검증 |
| S6 | 음성 답변 실패 시 텍스트 전환 | `voice.spec.ts` 3개 (10장 한계 참고) | 검증 |

참고: 기획서 S2, REQ-ITV-03, REQ-LLM-04는 질문 세트 생성 실패만 면접 실패와 환불이고 꼬리 질문 실패는 면접을 이어 가도록 정했다(아키텍처 설계서 3.3.2절). E2E는 두 경우를 모두 검증한다.

### 11.5 남은 기록

- 테스트 실행 결과, CI 링크, 커버리지 수치는 [제출 문서 3장](09-submission.md#3-테스트와-검증)에 정리했다 (2026-12-08 main `2245497`: 백엔드 단위 834, 통합 370, 프론트 253, E2E 41 모두 통과, 백엔드 라인 95.5%, 분기 80.6%, 프론트 라인 90.0%, 분기 86.2%)
