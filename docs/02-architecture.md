# AI 모의면접 플랫폼 아키텍처 설계서

| 항목 | 내용 |
|------|------|
| 문서 버전 | v0.1 (초안) |
| 작성일 | 2026-12-04 |
| 관련 문서 | [기획서](01-spec.md), [테스트 전략](03-testing.md), [에이전트 작업 방식](04-agent-workflow.md), [기술 결정 기록](06-decisions.md), [배포 안내](07-deploy.md) |

> 이 문서는 "어디에 무엇을 만들지"의 기준이다. 여러 에이전트가 병렬로 구현할 때 모듈 경계, 의존 방향, API 경로는 이 문서를 따른다. 바꿔야 하면 먼저 [기술 결정 기록](06-decisions.md)에 결정을 추가한다.

---

## 1. 시스템 구성

![시스템 구성도](images/architecture.svg)

| 구성 요소 | 역할 | 호스팅 |
|-----------|------|--------|
| Next.js | 화면 렌더링, 입력 검증(사용자 경험용), `/api/**` 요청을 백엔드로 전달 | Vercel |
| Spring Boot | 모든 비즈니스 로직, 인증, 데이터 저장, LLM 호출, 파기 스케줄러 | Heroku web dyno (Basic) |
| PostgreSQL | 모든 데이터 (이력서 원본 포함) | Heroku Postgres (Essential) |
| LLM API | 공고 분석, 질문 생성, 꼬리 질문, 채점 | 외부 API (Claude). 개발, CI, 데모는 가짜 LLM |
| GitHub Actions | 테스트, 빌드, 배포 | GitHub |

원칙: 비즈니스 규칙은 Spring에만 둔다. Next.js의 입력 검증은 사용자 경험을 위한 것이고, 같은 규칙을 서버가 반드시 다시 검증한다. ([ADR-002](06-decisions.md#adr-002-nextjs는-화면만-담당한다))

## 2. 저장소 구조

```
/
├─ AGENTS.md, CLAUDE.md          에이전트 작업 지침
├─ README.md
├─ docs/                         기획서, 설계서, 테스트 전략, 개발 기록 (md 원본 + PDF)
├─ backend/                      Spring Boot (Kotlin, Gradle Kotlin DSL)
│  ├─ src/main/kotlin/com/mockinterview/...
│  ├─ src/main/resources/db/migration/   Flyway SQL
│  ├─ src/test/kotlin/...                단위, 통합, 아키텍처 테스트
│  └─ Dockerfile                         Heroku 컨테이너 배포용
├─ frontend/                     Next.js (TypeScript)
│  ├─ src/app/                   라우트
│  ├─ src/features/<모듈>/       화면 컴포넌트, 훅
│  ├─ src/lib/api/               OpenAPI에서 생성한 타입과 클라이언트
│  └─ src/test/                  MSW 핸들러, 테스트 유틸
├─ e2e/                          Playwright 시나리오 (S1–S6)
├─ load/                         k6 스크립트
├─ scripts/                      전체 검증, 문서 PDF 변환 등
├─ docker-compose.yml            로컬과 E2E용 PostgreSQL
└─ .github/                      CI 워크플로, Issue, PR 템플릿
```

## 3. 백엔드 설계

### 3.1 모듈과 패키지

모듈형 모놀리스로 만든다. 기획서의 모듈 하나가 패키지 하나다.

| 패키지 | 기획서 모듈 | 책임 |
|--------|-------------|------|
| `auth` | AUTH | 가입, 로그인, JWT 쿠키, 역할 |
| `jobposting` | JD | 공고 저장, 역량 추출, 질문 세트 생성 요청 |
| `resume` | RES | 이력서 업로드, 텍스트 추출, 경험 추출, 부족 역량 분석 |
| `interview` | ITV | 면접 세션 상태 머신, 질문, 답변, 제한 시간, 멱등 제출 |
| `evaluation` | EVAL | 채점 요청, 총점, 등급 계산, 리포트 |
| `analysis` | ANA | 답변 지표 계산 (LLM 미사용, 순수 함수) |
| `llm` | LLM, INJ, PII 경유 | LLM 게이트웨이, 유일한 LLM 호출 입구 |
| `privacy` | PII, RET | 마스킹 함수, 보관 기한 계산, 파기 작업 |
| `credit` | CRD | 이용권 원장, 모의 결제, 차감, 환불 |
| `share` | SHR | 공유 링크 발급, 만료, 열람 |
| `admin` | ADM | 운영 지표 조회 |
| `growth` | GRW | 점수 추이, 약점 재출제 |
| `common` | 없음 | 시간(Clock), 오류 응답 형식, 멱등 키 처리 |

각 패키지 안은 4계층으로 나눈다.

| 계층 | 내용 | 규칙 |
|------|------|------|
| `api` | 컨트롤러, 요청, 응답 DTO | 도메인 객체를 그대로 응답하지 않는다 |
| `application` | 유스케이스 서비스, 트랜잭션 경계 | 다른 모듈은 이 계층의 서비스로만 호출한다 |
| `domain` | 엔티티, 정책, 순수 계산 로직 | Spring에 의존하지 않는다. 그래서 단위 테스트가 빠르고 변이 테스트 대상이 된다 |
| `infra` | JPA 리포지토리, 외부 연동 어댑터 | |

### 3.2 의존 규칙 (ArchUnit 테스트로 강제)

1. `domain`은 `api`, `application`, `infra`와 Spring 프레임워크에 의존하지 않는다.
2. 다른 모듈의 `domain`, `infra`에 직접 접근하지 않고 `application` 서비스를 통한다.
3. `llm.infra`(실제 LLM 클라이언트)는 `llm` 패키지 밖에서 참조할 수 없다. 모든 LLM 호출은 `LlmGateway`를 거친다.
4. 현재 시각은 `java.time.Clock` 빈으로만 얻는다. `LocalDateTime.now()` 직접 호출 금지.

이 규칙은 에이전트가 구조를 무너뜨렸을 때 CI에서 바로 잡아내기 위한 장치다.

### 3.3 LLM 호출 경로

모든 LLM 작업(역량 추출, 질문 생성, 꼬리 질문, 채점)은 아래 순서를 반드시 통과한다.

| 단계 | 구성 요소 | 하는 일 | 관련 요구사항 |
|------|-----------|---------|---------------|
| 1 | `PiiMasker` | 전화번호, 이메일, 주민번호, 주소, 본인 이름을 가림 | REQ-PII-01–06 |
| 2 | `InjectionGuard` | 공격 문장 탐지, 무력화, 탐지 기록 | REQ-INJ-02 |
| 3 | `PromptBuilder` | 버전이 붙은 프롬프트 템플릿, 사용자 입력은 구분자로 감싼 데이터 영역에만 | REQ-INJ-01 |
| 4 | `LlmClient` | 실제 구현 또는 가짜 구현. 호출당 타임아웃 25초, 답변 채점만 90초(작업별 설정, 백그라운드 작업이라 Heroku 30초 제한과 무관), 일시적 오류만 재시도 최대 2회(0.5초, 1초 지수 백오프) | REQ-LLM-01, 02 |
| 5 | `SchemaValidator` | 작업별 출력 스키마 검증, 실패 시 1회 재요청 | REQ-LLM-03 |
| 5.5 | `LlmTask.withPlainText` | AI가 만든 문장 필드에서 가운뎃점, 긴 대시, 화살표, 이모지를 정리(`llm.domain.PlainTextRules`) | REQ-LLM-07 |
| 6 | `OutputGuard` | 점수 범위, 전 항목 만점, 시스템 프롬프트 표식 유출 검사 | REQ-INJ-03, 04 |
| 7 | `LlmCallLogger` | 작업, 프롬프트 버전, 토큰, 지연, 성공 여부 기록 | REQ-LLM-05 |

`LlmClient` 구현은 환경변수 `LLM_PROVIDER`로 고른다.

| 값 | 구현 | 사용처 |
|----|------|--------|
| `fake` | `FakeLlmClient`, 작업별로 미리 정한 응답을 돌려줌. 시나리오 설정으로 타임아웃, 잘못된 JSON, 범위 밖 점수, 인젝션에 오염된 출력을 재현 | 단위, 통합 테스트, E2E, CI, 데모 계정 |
| `real` | `ClaudeLlmClient`, Claude API(공식 Java SDK `com.anthropic:anthropic-java`), 모델 `claude-opus-5-5` | 운영 |

구현 위치와 규칙 (Issue #4)

- 입구는 `llm.application.LlmGateway.execute(task, input, LlmCallContext(userId, forceFake))` 하나다. 작업 정의(`CompetencyExtractionTask`, `QuestionGenerationTask`, `FollowUpQuestionTask`, `AnswerScoringTask`)와 입력, 출력 타입은 `llm.application.task`에 있다.
- 1, 2단계와 6단계는 `LlmInputFilter`, `LlmOutputFilter` 빈의 `order` 순서로 끼어든다. `PiiMaskingInputFilter`(100)는 `privacy.application.PiiMaskingService`로 데이터 영역 전체를 함께 가린다(#5). `InjectionGuardInputFilter`(200)는 `llm.application.InjectionGuard`로 공격 문장이 든 문장을 `[차단된 지시문]`으로 바꾸고 `injection_events`에 문장마다 한 행(사용자, 출처, 패턴 ID, 시각)을 남긴다(#6). `OutputGuardFilter`는 시스템 프롬프트 표식 유출(모든 작업)과 범위 밖 점수, 근거 없는 전 항목 만점(채점)을 거부하고, 거부는 스키마 실패와 같은 횟수만큼 재요청된다.
- 탐지 규칙은 `llm.domain.InjectionDetector`, 출력 규칙은 `llm.domain.OutputGuardRules`(순수 함수)에 있다. 공격, 정상 문장 세트는 `backend/src/test/resources/injection/attacks.txt`, `benign.txt`다. 공고, 이력서 모듈은 저장 응답에 경고를 실으려고 `InjectionGuard.inspect(text)`를 부르고(기록하지 않음) 화면은 `frontend/src/features/injection/InjectionWarning`으로 보여 준다. 공고는 등록, 재분석, 상세 응답의 `injectionWarning.blockedCount`로 싣는다(저장하지 않고 응답할 때마다 계산, #39). 전 항목 만점 근거 최소 글자 수는 `app.llm.output-guard.min-perfect-rationale-length`(20)다.
- 화면 문구 규칙(가운뎃점, 긴 대시, 화살표, 이모지 금지)은 프롬프트 공통 머리말(`PromptBuilder.WRITING_RULES`)로 요청하고, 모델이 어겨도 남지 않게 게이트웨이가 `toOutput` 직후 `task.withPlainText`로 AI 문장 필드를 정리한다(#87). 규칙은 `llm.domain.PlainTextRules`(순수 함수, `scripts/text/plain_text.py`와 같은 문자 기준)다. 가운뎃점, 긴 대시, 화살표는 쉼표로, 이모지는 지운다. 정리 대상은 역량 이름과 설명, 질문 문장, 경험 제목과 설명, 부족 역량 근거, 꼬리 질문, 채점 근거, 피드백, 개선 답안, 강점, 약점이다. 입력과 맞춰 보는 참조 필드(질문 생성, 부족 역량 분석의 `competency`)와 사용자 입력(공고, 이력서, 답변)은 바꾸지 않는다.
- 마스킹 규칙은 `privacy.domain.PiiMasker`(순수 함수)에 있다. 다른 모듈이 저장용 마스킹본이 필요하면 `PiiMaskingService.mask`나 `maskAll`을 부른다(REQ-PII-07).
- `forceFake=true`면 `LLM_PROVIDER`와 관계없이 가짜 LLM을 쓴다 (데모 계정).
- 최종 실패는 `LlmUnavailableException`(`code: LLM_UNAVAILABLE`, 503)으로 알린다. 면접 `FAILED`, 이용권 환불(REQ-LLM-04)은 이 예외를 받은 면접(#9), 이용권(#7) 모듈이 한다.
- 실제 클라이언트 요청: `output_config.effort`를 작업별로 명시(`app.llm.tasks.*`), 구조화된 출력(`output_config.format` JSON 스키마)을 쓰되 받은 뒤 우리 스키마로 다시 검증, `thinking`은 보내지 않음(이 모델의 기본은 adaptive, `disabled`, `budget_tokens`는 400), 강제 `tool_choice` 미사용, 서버 측 폴백 `fallbacks: "default"`(beta `server-side-fallback-2026-07-01`). `stop_reason`이 `refusal`이거나 `max_tokens`면 재시도하지 않는 실패. SDK 재시도는 0으로 꺼서 게이트웨이와 이중 재시도하지 않는다.
- 호출 기록 `llm_call_logs`는 공급자를 부를 때마다 한 행이며 본문을 저장하지 않는다. 호출한 쪽 트랜잭션이 롤백되어도 남도록 별도 트랜잭션으로 쓴다.

### 3.3.1 LLM 작업의 비동기 실행 (ADR-012)

| 단계 | 하는 일 |
|------|---------|
| 1 | 요청을 받으면 도메인 엔티티에 작업 상태 `PENDING`을 저장하고 202 Accepted와 리소스 ID를 돌려준다 |
| 2 | 작업 실행기(별도 스레드 풀)가 `LlmGateway`를 호출한다 |
| 3 | 성공하면 결과를 저장하고 `DONE`, 최종 실패하면 `FAILED`와 보상(이용권 환불 등)을 한 트랜잭션에서 처리한다 |
| 4 | 상태가 바뀔 때마다 해당 사용자의 SSE 스트림으로 이벤트를 보낸다. 화면은 같은 상태를 조회 API로도 확인할 수 있다 |
| 5 | 시작 시와 주기적으로 5분 넘게 `PENDING`인 작업을 `FAILED`로 바꾸고 보상한다 (dyno 재시작 대비, 멱등) |

통합 테스트는 작업 실행기를 호출 스레드에서 바로 실행하는 구현으로 바꿔 결정적으로 검증한다.

구현 위치와 사용법 (Issue #8, 공고 분석이 첫 사용자. 다음 모듈은 아래 순서를 그대로 따른다)

| 구성 요소 | 위치 | 역할 |
|-----------|------|------|
| `BackgroundJobs` | `common.async` | 작업 제출 입구. `submitAfterCommit(name) { ... }`는 트랜잭션 안이면 커밋된 뒤에, 밖이면 바로 실행기에 넘긴다. 롤백되면 제출하지 않는다. 작업이 던진 예외는 잡아서 기록한다 |
| `JobExecutor` | `common.async` | 실행기 인터페이스. 운영은 `ThreadPoolJobExecutor`(스레드 이름 `llm-job-`), 통합 테스트는 `ManualJobExecutor`(test 소스, `@Primary`) |
| `UserEventHub` | `common.events` | 사용자별 SSE 연결 관리. `publish(userId, UserEvent.statusChanged(resourceType, id, status))`는 트랜잭션 안이면 커밋 뒤에 보낸다. 한 사용자의 연결이 여럿이면 모두에게 보낸다 |
| `EventStreamController` | `common.api` | `GET /api/events` (로그인 필요). 연결 직후 `CONNECTED`, 그 뒤 `STATUS_CHANGED` 이벤트와 15초마다 heartbeat 주석 |
| `StaleJobHandler` | `common.async` | 오래 멈춘 작업 복구에 참여하는 모듈이 구현하는 인터페이스. 빈으로 등록하면 자동으로 불린다 |
| `StaleJobRecovery` | `common.async` | 등록된 모든 `StaleJobHandler`에 `현재 시각 - app.async.stale-after(5분)`를 넘긴다. 시작 시와 1분마다 실행(`AsyncSchedules`) |
| `AsyncProperties` | `common.async` | `app.async.*` 정책 값: 스레드 수, 큐 크기, 5분 기준, 검사 주기, heartbeat 15초, SSE 최대 유지 30분, 주기 작업 켜기 |

이벤트 형식 (SSE `event:` 이름이 `type`과 같다)

```
event:STATUS_CHANGED
data:{"type":"STATUS_CHANGED","resourceType":"JOB_POSTING","resourceId":12,"status":"DONE"}
```

이벤트에는 결과 본문을 싣지 않는다. 화면은 이벤트를 받으면 조회 API를 다시 부른다. `resourceType` 값은 모듈이 정한다(공고 `JOB_POSTING`, 면접 `INTERVIEW`). 면접 이벤트의 `status`는 면접 상태이며, 질문이나 꼬리 질문이 준비되어도 `IN_PROGRESS`로 온다(화면은 조회 API로 단계를 다시 읽는다).

새 모듈이 비동기 LLM 작업을 붙이는 순서 (`jobposting.application.JobPostingService`, `JobPostingAnalyzer` 참고)

1. 엔티티에 작업 상태(`PENDING`/`DONE`/`FAILED`)와 요청 시각(예: `analysis_requested_at`) 컬럼을 둔다. 시각은 DB 정밀도(마이크로초)로 잘라 저장한다
2. 요청 처리(트랜잭션 안): 엔티티를 `PENDING`으로 저장하고 `backgroundJobs.submitAfterCommit(...)`으로 작업을 제출한 뒤 202를 돌려준다. 작업 스레드에는 로그인 정보가 없으므로 `LlmCallContext(user.id, forceFake = user.isDemo)`와 요청 시각을 미리 람다에 담는다
3. 작업: 짧은 읽기 트랜잭션으로 입력을 꺼내고, 트랜잭션 밖에서 `LlmGateway`를 부른다(DB 연결을 잡은 채 LLM을 기다리지 않는다). 결과는 행을 잠그고(`SELECT ... FOR UPDATE`) 아직 같은 요청 시각의 `PENDING`일 때만 `DONE`이나 `FAILED`로 바꾼다. 실패의 보상(환불 등)도 같은 트랜잭션에서 한다
4. 상태를 바꿨으면 같은 트랜잭션 안에서 `userEventHub.publish(...)`를 부른다(커밋 뒤 전송)
5. `StaleJobHandler`를 구현한 빈을 만든다: `WHERE status = 'PENDING' AND requested_at < :staleBefore` 조건부 UPDATE로 `FAILED`로 바꾸고(멱등, 정확히 5분은 유지), 보상은 멱등 키로 중복을 막고, 바뀐 행마다 이벤트를 보낸다

이벤트로 이어지는 작업의 복구 (Issue #53)

작업 상태 행을 이벤트 처리기가 만드는 경우(예: 면접 COMPLETED 커밋 뒤 `InterviewCompleted`를 받아 평가를 만듦)에는, 처리기가 실패하거나 그 사이 서버가 재시작되면 PENDING 행조차 없어서 5단계 복구에 걸리지 않는다. 이런 경우는 "있어야 할 행이 없는 것"을 찾는 `StaleJobHandler`를 따로 둔다.

| 처리기 | 대상 | 동작 |
|--------|------|------|
| `MissingEvaluationHandler` (`evaluation-missing`) | 끝난 지 `app.async.stale-after`(5분)를 넘긴 COMPLETED 면접 중 평가가 없는 것 (정확히 5분은 정상 처리 중으로 보고 둔다) | 평가를 PENDING으로 만들고 채점을 제출한다. 면접당 평가 유일 제약과 `ON CONFLICT DO NOTHING`이라 두 번, 동시에 돌아도 평가는 하나이고 제출도 한 번이다 |

평가가 아직 없는 동안 리포트 API는 `PREPARING`을 돌려주고 화면은 "평가 준비 중"을 보여 준다. 평가가 만들어지면 `INTERVIEW_REPORT` 이벤트(`PENDING`)가 가서 화면이 다시 읽는다.

주의

- 작업은 제출한 스레드에서 돌리면 안 된다. 제출이 일어나는 afterCommit 시점의 스레드에는 끝난 트랜잭션이 아직 묶여 있어서, 작업의 `TransactionTemplate`이 거기에 참여하면 변경이 커밋되지 않는다(개발 기록 사례 7). 그래서 실행기가 가득 차도 `CallerRunsPolicy`를 쓰지 않고 거부한다. 거부된 작업은 PENDING으로 남았다가 복구가 `FAILED`로 바꾼다
- SSE 연결은 dyno 메모리에만 있다. dyno가 여러 개가 되면 공유 브로커가 필요하다
- Spring Security는 비동기 응답이 끝날 때의 재디스패치(`DispatcherType.ASYNC`)를 허용한다. 첫 요청에서 이미 인증을 통과했다

테스트에서 쓰는 법

- 통합 테스트(`IntegrationTest`)는 `ManualJobExecutor`를 쓴다. 기본은 새 스레드에서 실행하고 끝날 때까지 기다리므로 요청이 끝나면 작업도 끝나 있다. `jobExecutor.hold()` 후 요청하면 `PENDING`을 관찰할 수 있고, `jobExecutor.runQueued()`로 실행한다
- 주기 작업은 `app.async.scheduling-enabled=false`로 꺼져 있다. `StaleJobRecovery.recoverStaleJobs()`와 `UserEventHub.sendHeartbeats()`를 직접 부르고, 시간은 `MutableClock`으로 옮긴다
- SSE는 MockMvc로 `GET /api/events`를 열어 두고(`asyncStarted`) `response.contentAsString`에 쌓인 이벤트를 확인한다. 테스트가 끝나면 `userEventHub.closeAll()`
- 프론트는 `src/lib/events.ts`의 `subscribeUserEvents`로 구독하고, 테스트에서는 `src/test/fake-event-source.ts`의 `FakeEventSource.install()`로 EventSource를 대신한다(REST는 MSW). 연결 실패 시 조회 API 주기 호출로 대체하는 예는 `features/job-postings/useJobPosting.ts`
- 배포 환경 확인 필요: SSE가 Vercel 프록시를 거쳐도 끊기지 않는지는 배포(#11) 후 확인한다(ADR-003). 로컬 Next.js rewrites를 거치는 연결은 E2E에서 확인했다

### 3.3.2 면접 세션 (Issue #9)

| 구성 요소 | 위치 | 역할 |
|-----------|------|------|
| `InterviewStateMachine` | `interview.domain` | 기획서 8장 표. 표에 없는 전이는 `InvalidTransitionException`, 서비스가 409 `INVALID_STATE`로 바꾼다 |
| `InterviewRules` | `interview.domain` | 꼬리 질문 상한, 제한 시간, 답변 길이, 만료, 하루 시작 상한의 순수 판단. 값은 `app.interview.*` |
| `InterviewService` | `interview.application` | 시작, 조회(이어하기), 답변 제출, 포기 |
| `InterviewQuestionGenerator`, `FollowUpQuestionGenerator` | `interview.application` | 질문 세트(`QuestionSetService`)와 꼬리 질문(`FollowUpQuestionTask`)을 작업 실행기에서 만든다 |
| `InterviewStaleJobHandler`, `InterviewExpiryHandler` | `interview.application` | 5분 넘게 멈춘 질문 생성(`FAILED`와 환불), 꼬리 질문(다음 질문으로), 24시간 만료(`EXPIRED`, 답변 0개면 환불) |
| `InterviewCompleted` | `interview.application` | `COMPLETED`가 될 때 같은 트랜잭션에서 발행하는 이벤트. 평가 모듈(#10)이 `@TransactionalEventListener(AFTER_COMMIT)`로 받아 채점을 시작한다 |

- 진행 위치는 `interviews.position_seq`, `position_follow_up`이다. 꼬리 질문 생성 중(`follow_up_status = PENDING`)에는 방금 답한 질문을 가리킨다
- 답변 뒤 단계: 건너뛰지 않았고 꼬리 질문 차수가 상한(2)보다 작으면 꼬리 질문, 아니면 다음 본 질문, 마지막이면 `COMPLETED`
- 꼬리 질문 생성이 최종 실패하면 면접을 실패시키지 않고 꼬리 질문 없이 다음 질문으로 간다(환불 없음). 질문 세트 생성 실패만 `FAILED`와 환불이다
- 제한 시간과 만료는 정책 값 정각까지 허용한다(180초 정각 제출은 정상, 24시간 정각은 유지). 제한 시간을 넘긴 답변은 거부하지 않고 `timed_out`으로 저장한다
- 하루 시작 상한은 한국 시간(`app.interview.daily-limit-zone`) 자정 기준이다. 시스템 실패(`FAILED`)한 면접은 세지 않고 포기, 만료는 센다
- 포기, 만료 환불의 "답변 0개"는 건너뛰기 답변도 답변으로 센다
- 조회, 답변, 포기 요청은 먼저 별도 트랜잭션에서 만료를 판단한다. 뒤의 요청이 409로 롤백되어도 만료와 환불은 남는다
- 공고 주소 등록(ADR-017): `POST /api/job-postings`는 `url`(필수)과 `rawText`(선택)를 받는다. `rawText`가 없으면 `JobPostingService`가 트랜잭션 밖에서 포트 `PostingPageReader`로 페이지를 읽고, 저장만 `TransactionTemplate`으로 묶는다. 구현은 `jobposting.infra`의 `PostingPageFetcher`(HTTP)와 `PostingTextExtractor`(Jsoup, JSON-LD `JobPosting`을 먼저 보고 없으면 메뉴, 머리말, 바닥글을 뺀 화면 글자)다. 내부망 주소(루프백, 사설망, 링크 로컬, 공유 주소, IPv6 고유 로컬)로는 요청하지 않고, 넘겨주기는 주소마다 다시 검사하며 3번까지, 응답은 HTML만 2MB까지, 연결과 머리말 대기 10초, 넘겨주기와 본문 받기를 합친 한 번의 읽기 30초다(`app.job-posting.fetch`). IPv4를 품은 IPv6(NAT64, 6to4, IPv4 호환)는 품은 IPv4로 다시 검사하고 Teredo는 막는다. 페이지 읽기는 `PostingFetchLimiter`가 사용자마다 1분에 5번, 한 번에 1건으로 제한한다(`app.job-posting.rate-limit`, 서버 메모리, 넘으면 429 `RATE_LIMITED`). 로컬 실행과 E2E, 통합 테스트만 `allow-private-hosts`로 내부 주소를 허용한다. 읽지 못하면 422 `JOB_POSTING_FETCH_FAILED`이고 아무것도 저장하지 않는다. 그때 화면이 본문 붙여 넣기 칸을 열고 `url`과 `rawText`를 함께 보내면 페이지를 읽지 않는다. 주소는 `job_postings.source_url`에 두고 상세 응답의 `sourceUrl`로 준다
- 공고 삭제: 공고 모듈의 포트 `JobPostingUsage`를 면접 모듈이 구현한다. 면접에 쓴 공고는 `deleted_at`만 채워 목록, 상세, 새 면접 선택에서 숨기고, 면접 화면은 `JobPostingService.findForInterview`로 내용을 계속 보여 준다

### 3.3.3 평가와 리포트 (Issue #10)

| 구성 요소 | 위치 | 역할 |
|-----------|------|------|
| `ScoreCalculator` | `evaluation.domain` | 총점과 등급의 순수 계산 (변이 테스트 대상) |
| `EvaluationStarter` | `evaluation.application` | `InterviewCompleted`를 AFTER_COMMIT으로 받아 새 트랜잭션에서 평가를 PENDING으로 만들고 채점을 제출한다 |
| `EvaluationScorer` | `evaluation.application` | 작업 실행기에서 `AnswerScoringTask`로 채점하고 EVALUATED 또는 EVAL_FAILED로 바꾼다 |
| `EvaluationStaleJobHandler` | `evaluation.application` | 5분 넘게 PENDING인 채점을 EVAL_FAILED로 (재평가 가능) |
| `InterviewEvaluationPort` | `interview.application` | 평가 모듈이 쓰는 면접 입구: 소유권, 채점할 질문과 답변, 면접 상태 전이(EVALUATED, EVAL_FAILED) |

- 채점 단위: 꼬리 질문은 본 질문과 묶어 본 질문 하나당 한 번 채점한다. 본 질문을 건너뛴 질문은 LLM에 보내지 않고 1점이다. 전부 건너뛰면 LLM을 부르지 않는다
- 총점: 역량별 평균(질문이 없는 역량은 제외)을 가중치로 가중 평균하고, 가중치 합이 0이면 역량 평균의 단순 평균이다. (평균 - 1) / 4 x 100으로 0–100에 놓고 소수 둘째 자리에서 HALF_UP 반올림한다. 등급은 반올림한 값으로 정한다(89.995는 90.00이라 S)
- 점수 검증: 1–5 정수가 아닌 값(0, 6, 3.5, "4점")은 게이트웨이의 출력 스키마가 먼저 거부하고 재요청한다. `ScoreCalculator`도 한 번 더 확인한다
- 재평가는 EVAL_FAILED에서만, `app.evaluation.max-retries`(2)회까지, 이용권은 건드리지 않는다. 재평가가 또 실패하면 면접은 EVAL_FAILED 그대로다
- 리포트에 저장하는 LLM 문장(근거, 피드백, 개선 답안, 강점, 약점)은 `PiiMaskingService`로 마스킹한다. 답변은 이미 마스킹본이다
- SSE: `resourceType` `INTERVIEW_REPORT`, `resourceId`는 면접 ID, `status`는 평가 상태
- 답변 분석 지표(ANA)는 #15에서 채운다. 리포트 응답의 `answerMetrics`는 지금 null이다

### 3.3.4 이력서 (Issue #14)

| 단계 | 하는 일 |
|------|---------|
| 업로드 | `POST /api/resumes`(multipart) PDF만 받는다(ADR-016). PDF가 없거나 글만 보내면 400. PDF 5MB, 추출 텍스트 20,000자(앞뒤 공백 제외, 코드 포인트 기준)를 넘으면 400. PDF 텍스트는 Apache PDFBox 3으로 추출하고, 글자가 없는 PDF(이미지 스캔본), PDF가 아닌 파일, 암호가 걸린 PDF는 안내와 함께 400. 원본 파일과 원문은 `resumes`에 저장(ADR-008)하고 화면과 LLM에는 `PiiMaskingService`로 가린 `masked_text`만 쓴다 |
| 원본 보기 | `GET /api/resumes/{id}/original`(REQ-RES-05) 본인 이력서의 PDF 원본을 `inline`으로 보낸다. `Cache-Control: no-store, private`로 저장하지 않게 하고, 화면 안에 띄우려고 프레임은 같은 사이트만 허용한다(`X-Frame-Options: SAMEORIGIN`, 다른 사이트가 감싸는 것은 막음). 남의 것과 원본 파일이 없는 예전 글 이력서는 404, 파기 뒤에는 410 `RESUME_ORIGINAL_PURGED`. 상세 응답의 `originalAvailable`, `originalPurgedAt`으로 화면이 보기와 안내를 고른다 |
| 경험 추출 | 업로드가 커밋된 뒤 작업 실행기에서 `ExperienceExtractionTask`(0–15개). 경험을 하나도 찾지 못해도 `DONE`이고 화면에 "경험을 찾지 못했습니다"를 보여 주며, 그 이력서로 면접을 시작하면 부족 역량 분석 없이 공고 기반 질문으로 진행한다. `PENDING`에서 `DONE`/`FAILED`, 바뀌면 SSE `RESUME` 이벤트. 실패하면 `POST /api/resumes/{id}/analysis`로 다시 분석 |
| 부족 역량 | `POST /api/resumes/{id}/gap-analyses`(202) 이력서와 공고 한 쌍마다 `GapAnalysisTask`로 공고 역량마다 근거 유무를 판단해 `resume_gap_analyses`, `resume_competency_evidence`에 남긴다. 근거가 없는 역량이 부족 역량 |
| 면접 질문 | 면접 시작 요청의 `resumeId`(선택, 경험 추출이 끝난 내 이력서, 아니면 404/409). 질문 생성 작업 안에서 그 공고의 부족 역량 분석이 없으면 먼저 하고, `QuestionGenerationTask`에 경험과 부족 역량, 최소 개수(경험 기반 40% 올림, 부족 역량 1개 이상, `QuestionSetPolicy`)를 넘긴다. 질문마다 출처(`questions.source`: JD, RESUME, GAP)를 저장하고 화면에 표시한다. 부족 역량 분석이 끝내 실패하면 질문 생성 실패와 같게 `FAILED`와 환불 |
| 인젝션 경고 | 공고와 같은 방식(#39): 응답할 때마다 `InjectionGuard.inspect(masked_text)`의 차단 문장 수를 `injectionWarning`으로 싣는다 |

PDF 추출 라이브러리로 PDFBox 3.0.8을 고른 이유: 순수 자바라 네이티브 의존성이 없어 Heroku 컨테이너와 CI에서 그대로 돌고, JDK 8 이상만 요구해 JDK 17, Spring Boot 4.2와 충돌하지 않으며, Apache 2.0 라이선스다. 글자 인식(OCR)은 하지 않는다(이미지 스캔본은 글자를 고를 수 있는 PDF로 다시 저장하도록 안내).

업로드 한도는 `spring.servlet.multipart.max-file-size` 10MB로 넉넉히 두고(넘으면 Problem Details 400), 5MB 규칙은 서비스가 검사한다.

### 3.3.5 개인정보 보관과 파기 (Issue #17)

| 항목 | 동작 |
|------|------|
| 원본 파기 (RET-01) | `privacy.domain.RetentionPolicy`: 업로드 후 지난 날수(24시간 단위, 버림)가 0일째부터 29일째까지 보관, 30일째부터 파기. `PurgeService`가 1시간마다(`app.retention.purge-interval`, `app.async.scheduling-enabled`가 켜졌을 때) `resume_originals` 행을 지우고 `resumes.purged_at`을 남긴다. 마스킹본과 추출한 경험은 남긴다 |
| 멱등과 기록 (RET-04) | 원본마다 조건부 삭제(별도 트랜잭션)라 여러 번, 동시에 실행해도 한 번만 지운다. 실행마다 `purge_runs`에 대상 건수와 삭제 건수. 운영자는 `POST /api/admin/purge-runs`로 바로 실행한다 |
| 모듈 경계 | 파기 판단과 기록은 privacy, 원본 저장과 삭제는 resume(`ResumeOriginalStore` 포트를 resume.infra가 구현). privacy는 resume에 의존하지 않는다 |
| 회원 탈퇴 (RET-02) | `DELETE /api/me`: 사용자 행을 지우면 외래 키(ON DELETE CASCADE)로 이력서와 원본, 공고(숨긴 것 포함), 면접, 질문, 답변, 평가, 지갑, 리프레시 토큰이 한 문장에서 지워지고, 이용권 원장, 결제, 인젝션 탐지 기록은 사용자 열만 NULL(익명화)로 남는다. 인증 필터는 요청마다 사용자가 남아 있는지 확인해 탈퇴 직후의 액세스 토큰도 막는다. 탈퇴하면 그 사용자의 열린 SSE 연결도 끊는다(#67). 데모 계정은 403 |
| 직접 삭제 (RET-03) | 이력서 하나(`DELETE /api/resumes/{id}`), 면접 기록 하나(`DELETE /api/interviews/{id}`, 그 면접에만 쓰여 숨긴 공고도 함께 지움), 내 데이터 전체(`DELETE /api/me/data`, privacy가 각 모듈의 application 서비스로 지움). 진행 중인 면접은 먼저 포기해야 한다(409). 시스템 실패가 아닌 면접을 지우면 사용자와 시작 시각만 `deleted_interview_starts`에 남겨 하루 시작 상한(REQ-LLM-06)에 계속 센다(#67). 공유 링크 무효화는 #18 |

### 3.3.6 실시간 표시 (Issue #16, ADR-013)

검사를 통과해 저장된 질문, 꼬리 질문, 질문별 피드백을 커밋 뒤에 조각으로 나눠 면접 스트림으로 보낸다. 실제 생성 대기 시간은 줄지 않는다(ADR-013 결과).

| 구성 요소 | 위치 | 역할 |
|-----------|------|------|
| `interviewStreamHub` | `common.config.AsyncConfig` | 면접 ID를 키로 하는 두 번째 `UserEventHub`. 사용자 이벤트 허브(`@Primary`)와 따로 둔다. heartbeat는 모든 허브에 15초마다 보낸다 |
| `ChunkedTextSender` | `common.events` | `TextChunks.split`(코드 포인트 단위, 조각을 이으면 원문)으로 나눠 `app.realtime.chunk-interval` 간격으로 보낸다. 연결이 없으면 보내지 않는다 |
| `StreamSnapshotSource` | `common.events` | 연결할 때 먼저 보낼 완성본을 모듈마다 더하는 인터페이스. 평가 모듈이 구현하므로 면접 모듈은 평가 모듈을 모른다 |
| `QuestionStreamer` | `interview.application` | `InterviewLifecycle.publish`에서 지금 질문이 새로 정해졌으면 커밋 뒤 `question-chunk`를 보낸다. 같은 질문은 한 번만 보낸다 |
| `FeedbackStreamer` | `evaluation.application` | 채점 결과가 저장되면 커밋 뒤 본 질문 번호 순서로 `feedback-chunk`를 보낸다. 평가가 끝난 면접에 연결하면 `feedback-snapshot`을 준다 |
| `InterviewController` | `interview.api` | `GET /api/interviews/{id}/stream`. 남의 면접은 404. 프록시가 버퍼링하지 않도록 `/api/events`와 같은 헤더를 붙인다 |

| 이벤트 | 데이터 | 언제 |
|--------|--------|------|
| `question-snapshot` | `{questionId, text}` | 연결 직후, 지금 질문이 있으면 |
| `question-chunk` | `{questionId, index, total, text}` | 질문, 꼬리 질문이 저장된 뒤 |
| `feedback-snapshot` | `{seq, text}` | 연결 직후, 평가가 끝났으면 질문마다 |
| `feedback-chunk` | `{seq, index, total, text}` | 채점 결과가 저장된 뒤 (재평가 성공 포함) |

- 실패한 생성과 채점은 저장되지 않으므로 보낼 것이 없다 (REQ-RT-03)
- 화면(`frontend/src/lib/chunked-text.ts`)은 (키, 순서 번호)로 조각을 한 번만 받는다. 완성본을 받거나 연결이 끊기면 그 텍스트는 조회 API 값으로 보인다. 조회로 이미 다 보인 텍스트의 조각은 무시해서 글자가 줄어들지 않는다 (REQ-RT-02)
- 면접 기록을 지우거나 데이터 전체 삭제, 탈퇴를 하면 커밋 뒤에 그 면접들의 스트림 연결을 끊는다(`InterviewStreamCloser`, Issue #72). 탈퇴는 인증 모듈의 `WithdrawalListener`로 알린다. 삭제가 거부되면 연결은 그대로다
- 답변 제출과 리포트 내용의 기준은 언제나 조회 API다. 스트림이 열리지 않아도 지금처럼 동작한다
- 면접 화면은 진행 중일 때, 리포트 화면은 채점 중인 리포트를 본 뒤부터 화면을 떠날 때까지 연결한다
- 통합 테스트는 `app.realtime.chunk-interval=0ms`로 기다리지 않는다. SSE 본문은 브라우저처럼 UTF-8로 읽는다(MockMvc 기본값은 ISO-8859-1)

### 3.3.4 성장 추적과 약점 재출제 (Issue #20)

- `GET /api/growth`: 평가가 끝난(EVALUATED) 면접만 회차 순서(평가 생성 시각, 즉 면접 완료 순서)로 보여 준다. 지운 면접은 평가가 함께 지워져 빠지고 남은 면접으로 회차를 다시 센다
- 약한 역량(`growth.domain.GrowthRules`): 역량별로 그 역량이 나온 최근 3회 점수(1–5, 역량 평균)를 평균해 소수 둘째 자리에서 반올림하고, 3.00 미만이면 약하다. 역량 이름은 공백, 대소문자 차이를 무시하고 맞춘다
- 질문 배분(`jobposting.domain.QuestionSetPolicy.pickWeakCompetencies`): 이력서 배분(경험 기반 40% 이상 올림, 부족 역량 1개 이상, REQ-RES-04)을 먼저 채우고 남은 자리에 약한 역량마다 WEAKNESS 질문을 하나씩, 약한 순서대로 넣는다. 지금 공고에 없는 역량은 넣지 않는다. 예: 5문항에 이력서가 있으면 경험 2, 부족 역량 1, 약한 역량 최대 2. 3문항이면 약한 역량 자리가 없다
- 면접 시작의 질문 생성 작업(`InterviewQuestionGenerator`)이 `GrowthService.weakCompetencyNames`로 약한 역량을 읽어 넘긴다. 출처는 `questions.source = 'WEAKNESS'`

### 3.3.7 음성 면접 (Issue #21, 프론트만)

서버는 바뀌지 않는다. 답변은 지금처럼 텍스트로 보낸다.

| 구성 요소 | 위치 | 역할 |
|-----------|------|------|
| `SpeechEngine` | `frontend/src/features/interviews/voice/speech.ts` | 음성 인식(Web Speech API, `ko-KR`)과 음성 합성을 감춘 인터페이스. 실제 구현은 마이크 권한(`getUserMedia`)을 먼저 확인한 뒤 인식을 시작한다. 테스트는 `SpeechEngineContext`로 가짜 구현을 넣는다 |
| `useVoiceAnswer` | `voice/voice.tsx` | 확정된 인식 결과를 답변 칸에 덧붙인다. 사용자가 고친 뒤 제출한다 (REQ-VOI-01). 면접 화면의 기본 답변 방식이고, 글 입력 칸은 글로 답할 때와 받아 적은 내용이 생겼을 때만 보인다. 권한 거부(`denied`), 미지원(`unsupported`), 인식 실패(`failed`)면 텍스트 입력으로 바꾸고 이유를 알린다 (REQ-VOI-02). 실패는 다시 시도할 수 있고, 거부와 미지원은 음성 버튼을 숨긴다 |
| `useReadAloudSetting`, `useQuestionReading` | `voice/voice.tsx` | 질문이 나오면 글과 함께 음성 합성으로 읽고, 다 읽으면 음성 답변 듣기를 자동으로 시작한다 (REQ-VOI-03, 01). 기본은 켜짐, 끈 설정은 `localStorage`(`mockinterview.voice.readAloud`, 읽기와 쓰기 모두 try/catch)에 기억한다. 음성 합성이 없거나 끝 알림이 오지 않으면(질문 길이에 비례한 시간이 지나면) 끝난 것으로 본다 |

- 음성 인식을 쓸 수 있을 때 "브라우저에 따라 말한 소리가 브라우저 회사의 서버로 전송될 수 있다"는 안내를 버튼 옆에 보인다(Chrome의 Web Speech API는 음성을 Google 서버에서 인식한다)
- 읽어 주기를 기본으로 끈 이유: 브라우저는 사용자 동작 없이 소리를 내는 것을 막을 수 있고, 처음 들어온 사용자에게 갑자기 소리가 나지 않게 한다

### 3.4 동시성과 정합성

| 대상 | 방법 | 관련 요구사항 |
|------|------|---------------|
| 이용권 차감, 운영자 회수 | 사용자별 지갑 행을 `SELECT … FOR UPDATE`로 잠근 뒤 잔액 확인과 원장 기록을 한 트랜잭션에서 처리. 운영자 회수도 같은 잠금으로 줄을 서서 면접 시작 차감과 동시에 와도 잔액이 음수가 되지 않는다 | REQ-CRD-03, 07 |
| 충전, 환불, 운영자 처리 중복 | 원장의 `idempotency_key` 유일 제약 (운영자 처리는 `admin:<운영자 번호>:<Idempotency-Key>`) | REQ-CRD-02, 04, 06 |

이용권 모듈이 다른 모듈에 제공하는 API (`credit.application.CreditService`, Issue #7)

| 메서드 | 동작 |
|--------|------|
| `deductForInterview(userId, interviewId)` | 1개 차감(`app.credit.interview-cost`). 잔액 부족이면 `CREDIT_INSUFFICIENT`(402). 같은 면접으로 다시 부르면 `ALREADY_DEDUCTED`(차감 없음). 면접 생성과 같은 트랜잭션에서 부른다 |
| `refundForInterview(userId, interviewId, reason)` | 그 면접으로 차감한 만큼 환불. 면접당 최대 1회, 멱등(`REFUNDED` / `ALREADY_REFUNDED` / `NOT_DEDUCTED`). 환불할지(시스템 실패는 환불, 포기와 만료는 답변 0개일 때만)는 면접 모듈이 판단한다 |
| `balance(userId)`, `ledger(userId)` | 잔액(지갑 없으면 0), 시간순 원장 |
| `purchase(userId, idempotencyKey, bundle)` | 모의 결제 충전 (Issue #13). 묶음은 `app.credit.purchase-bundles`(5, 10, 30)만. 지갑 행을 잠근 뒤 같은 사용자, 같은 멱등 키의 결제(`credit_purchases`)를 찾아 승인이면 처음 결과를, 거절이면 같은 거절을 돌려주고(결제 요청 없음) 시간 초과만 다시 결제한다. 승인되면 PURCHASE 원장(`purchase:<결제 ID>`), 잔액, 결제 상태를 한 트랜잭션에서 남긴다. 거절 `PAYMENT_DECLINED`(402), 시간 초과 `PAYMENT_TIMEOUT`(504)은 원장 변화 없이 결제 기록만 남는다 |

가입 지급은 `auth`가 가입과 데모 계정 생성 트랜잭션에서 `UserRegistered` 이벤트를 발행하고 `credit`이 같은 트랜잭션에서 받아 처리한다(지급 실패 시 가입 롤백). `/api/me`의 잔액은 `auth`의 포트 `CreditBalanceReader`를 `credit`이 구현해 채운다(credit이 auth에 의존하고 그 반대는 없다).
| 진행 중 면접 1개 제한 | 사용자당 `IN_PROGRESS` 면접에 대한 부분 유일 인덱스 | REQ-ITV-01 |
| 답변 중복 제출 | 질문별 답변 유일 제약 + 멱등 키 | REQ-ITV-05 |
| 상태 전이 | 엔티티의 낙관적 잠금(`@Version`) + 상태 머신에 정의된 전이만 허용 | REQ-ITV-08 |

### 3.5 오류 응답 형식

모든 오류는 RFC 9457 Problem Details 형식으로 응답한다.

```json
{ "type": "https://mock-interview/errors/insufficient-credit", "title": "이용권이 부족합니다",
  "status": 402, "code": "CREDIT_INSUFFICIENT", "detail": "잔여 이용권 0개", "instance": "/api/interviews" }
```

프론트엔드는 `code` 값으로 화면 메시지를 고른다. 주요 코드: `VALIDATION_FAILED`(400), `UNAUTHENTICATED`(401), `CREDIT_INSUFFICIENT`(402), `FORBIDDEN`(403), `NOT_FOUND`(404), `INVALID_STATE`(409), `DUPLICATE`(409), `SHARE_EXPIRED`(410), `RESUME_ORIGINAL_PURGED`(410, 보관 기간이 지나 이력서 원본을 지움), `JOB_POSTING_FETCH_FAILED`(422, 공고 페이지를 읽지 못함. `detail`에 이유), `RATE_LIMITED`(429), `LLM_UNAVAILABLE`(503), `PAYMENT_DECLINED`(402, 결제 거절), `PAYMENT_TIMEOUT`(504, 결제 응답 시간 초과).

## 4. API 개요

모든 경로는 `/api` 아래에 있다. 상세 명세는 Spring이 자동 생성하는 OpenAPI 문서(`/api/docs`)가 기준이다.

| 메서드 | 경로 | 설명 | 요구사항 |
|--------|------|------|----------|
| POST | `/auth/signup` | 가입 (이용권 3개 지급) | AUTH-01, CRD-01 |
| POST | `/auth/login`, `/auth/logout` | 로그인, 로그아웃(리프레시 토큰 계열 폐기, 쿠키 삭제) | AUTH-02 |
| POST | `/auth/refresh` | 리프레시 토큰으로 액세스, 리프레시 토큰 재발급(교체). 재사용 탐지 시 계열 폐기 | AUTH-02 |
| POST | `/auth/demo` | 데모 계정 바로 로그인 (`DEMO_ACCOUNT_ENABLED`가 아니면 404) | AUTH-05 |
| GET | `/me` | 내 정보(`id`, `email`, `role`, `isDemo`), 이용권 잔액 | AUTH-02, CRD-05 |
| DELETE | `/me` | 회원 탈퇴 (데모 계정은 403) | RET-02 |
| DELETE | `/me/data` | 내 데이터(이력서, 공고, 면접 기록) 모두 삭제. 계정과 이용권은 남음. 진행 중인 면접이 있으면 409 | RET-03 |
| GET | `/admin/credits/users?email=` | 이메일로 사용자 번호, 데모 여부, 잔액 조회 (ADMIN, 없는 이메일 404) | CRD-06 |
| POST | `/admin/credits/adjustments` | 이용권 부여, 회수 (ADMIN, `Idempotency-Key` 필수, 수량 1–100, 사유 필수, 잔액보다 많이 회수하면 409) | CRD-06, 07 |
| GET | `/admin/credits/adjustments` | 운영자 부여, 회수 최근 내역 (사용자 번호, 운영자 번호만) | CRD-06 |
| POST, GET | `/admin/purge-runs` | 이력서 원본 파기 작업 수동 실행과 실행 기록 (ADMIN) | RET-04 |
| POST, GET | `/job-postings` | 공고 등록(주소의 페이지를 읽어 본문을 얻고 202, 역량 추출은 비동기, 읽지 못하면 422 `JOB_POSTING_FETCH_FAILED`)과 목록 | JD-01, 02 |
| GET, DELETE | `/job-postings/{id}` | 공고 상세, 삭제 | JD-02 |
| POST | `/job-postings/{id}/analysis` | 분석에 실패한 공고 다시 분석 (202, 그 외 상태는 409) | JD-02 |
| GET | `/events` | 내 작업 상태 변화 스트림 (SSE, 15초 heartbeat) | ADR-012 |
| POST, GET | `/resumes` | 이력서 업로드(multipart, 202, 경험 추출은 비동기), 목록 | RES-01, 02 |
| GET, DELETE | `/resumes/{id}` | 이력서 상세(마스킹본, 경험, 인젝션 경고), 삭제 | RES-01, 02, RET-03 |
| POST | `/resumes/{id}/analysis` | 경험 추출에 실패한 이력서 다시 분석 | RES-02 |
| POST, GET | `/resumes/{id}/gap-analyses`, `/resumes/{id}/gap-analyses/{jobPostingId}` | 공고와 비교한 부족 역량 분석 요청(202)과 결과 | RES-03 |
| POST, GET | `/interviews` | 면접 시작(202, 이용권 차감, 질문은 비동기 생성. 402, 409, 429)과 내 면접 목록 | ITV-01, CRD-03, LLM-06 |
| GET | `/interviews/{id}` | 면접 상태와 현재 질문 (이어하기) | ITV-06 |
| POST | `/interviews/{id}/answers` | 답변 제출 (`Idempotency-Key` 헤더) | ITV-02–05 |
| POST | `/interviews/{id}/abandon` | 면접 포기 | ITV-07, CRD-04 |
| DELETE | `/interviews/{id}` | 면접 기록 삭제 (질문, 답변, 평가, 리포트 포함). 진행 중이면 409 | RET-03 |
| GET | `/interviews/{id}/stream` | 저장된 질문, 꼬리 질문, 질문별 피드백을 조각으로 보내는 스트림 (SSE, 15초 heartbeat, 연결하면 완성본 먼저) | RT-01–03, ADR-013 |
| GET | `/interviews/{id}/report` | 리포트 (평가 중, 실패, 완료). 진행 중 면접은 409 | EVAL-04, ANA |
| POST | `/interviews/{id}/report/retry` | 재평가 (202, EVAL_FAILED에서만 최대 2회, 그 외 409) | EVAL-05 |
| GET | `/credits/ledger` | 이용권 내역 | CRD-05 |
| POST | `/credits/purchases` | 모의 결제 충전 (`Idempotency-Key`) | CRD-02 |
| POST, GET | `/interviews/{id}/share-links` | 공유 링크 생성(201, 토큰은 이 응답에서만), 목록(상태, 열람 횟수, 마지막 열람 시각) | SHR-01, 04 |
| DELETE | `/share-links/{id}` | 공유 링크 취소 (남의 링크 404) | SHR-03 |
| GET | `/public/reports/{token}` | 공유 리포트 열람 (비로그인, 마스킹된 리포트만). 없는 토큰 404, 만료(정각부터)나 취소 410 | SHR-02, 03, 04 |
| GET | `/growth` | 회차별 총점과 등급, 역량별 점수 추이, 약한 역량(최근 3회 평균 3점 미만). 면접 결과 화면(`/results`)도 이 값과 면접, 공고 목록을 합쳐 쓴다 | GRW-01, 02, 03 |
| GET | `/notifications` | 내 알림 최신 30개와 안 읽은 알림 수 | NTF-02 |
| POST | `/notifications/{id}/read`, `/notifications/read-all` | 알림 하나, 또는 모두 읽음으로 (204, 남의 알림은 404) | NTF-02 |
| GET | `/admin/metrics?from&to` | 운영 지표 (한국 시간 날짜, 시작과 끝 포함, 기본 오늘까지 7일, 최대 92일, 그 외 400). 응답 필드는 고정이고 개인 식별 정보가 없다 | ADM-01–04 |
| GET | `/admin/ping` | 운영자 권한 확인 (`/admin/**`은 ADMIN만, 그 외 403) | AUTH-04 |

인증 경로(`/auth/signup`, `/auth/login`, `/auth/demo`, `/auth/refresh`, `/auth/logout`)와 `/health`, `/system/info`만 로그인 없이 호출할 수 있다. 상태를 바꾸는 요청(POST, PUT, PATCH, DELETE)은 `Origin`이 `APP_FRONTEND_ORIGIN`과 다르면 403이다.

## 5. 데이터 모델

| 테이블 | 주요 컬럼 | 관계와 제약 |
|--------|-----------|-------------|
| `users` | id, email, password_hash, name, role, is_demo, job_role, years, created_at, deleted_at | email 유일(소문자 정규화) |
| `refresh_tokens` | id, user_id, family_id, token_hash, created_at, expires_at, replaced_at, revoked_at | token_hash 유일, 원문은 저장 안 함 |
| `credit_wallets` | user_id, balance, updated_at | 사용자당 1행, 차감, 환불, 지급 시 잠금 대상, `balance >= 0` |
| `credit_ledger` | id, user_id, type, amount, interview_id, reason, idempotency_key, created_at, actor_id, note | idempotency_key 유일(`signup-grant:<userId>`, `interview-use:<interviewId>`, `interview-refund:<interviewId>`, `purchase:<id>`, `admin:<운영자 번호>:<키>`), 추가만 가능, USE와 ADMIN_REVOKE는 음수. user_id는 탈퇴 시 NULL(익명화). 운영자 부여, 회수(ADMIN_GRANT, ADMIN_REVOKE)는 처리한 운영자 번호(actor_id, 외래 키 없음)와 개인정보를 가린 사유(note)가 필수 (Issue #83) |
| `job_postings` | id, user_id, raw_text, job_role, years_of_experience, analysis_status, analysis_requested_at, analyzed_at, created_at, deleted_at | analysis_status는 PENDING, DONE, FAILED. PENDING만 담는 부분 인덱스(복구용) |
| `competencies` | id, job_posting_id, seq, name, description, weight | (job_posting_id, seq) 유일, weight 0에서 100 CHECK, 공고 삭제 시 함께 삭제 |
| `resumes` | id, user_id, title, source_type, file_name, masked_text, analysis_status, created_at, purged_at | 마스킹본. 원본을 파기하면 purged_at |
| `resume_originals` | resume_id, original_file(bytea), original_text, uploaded_at | 원본. 업로드 후 30일이 지나면 행을 지운다(ADR-008 추가) |
| `resume_experiences` | id, resume_id, seq, title, description | 추출한 경험 |
| `resume_gap_analyses`, `resume_competency_evidence` | 이력서와 공고 한 쌍, 역량마다 has_evidence, evidence | 부족 역량 |
| `resume_experiences` | id, resume_id, title, summary, competency_ids | |
| `interviews` | id, user_id, job_posting_id, resume_id, status, question_count, question_generation_status, question_generation_requested_at, follow_up_status, follow_up_requested_at, position_seq, position_follow_up, started_at, last_activity_at, ended_at, version | `(user_id) WHERE status='IN_PROGRESS'` 부분 유일 인덱스 |
| `questions` | id, interview_id, seq, follow_up_index, competency_id, competency_name, parent_id, text, source(JD/RESUME/GAP/WEAKNESS), asked_at, created_at | (interview_id, seq, follow_up_index) 유일, parent_id는 꼬리 질문의 본 질문 |
| `answers` | id, interview_id, question_id, text_masked, submitted_at, timed_out, skipped, idempotency_key | question_id 유일, (interview_id, idempotency_key) 유일 |
| `answer_metrics` | answer_id, char_count, sentence_count, filler_counts(jsonb), star(jsonb), numeric_count | |
| `evaluations` | id, interview_id, user_id, status(PENDING, EVALUATED, EVAL_FAILED), requested_at, evaluated_at, retry_count, total_score, grade, version, created_at | interview_id 유일, EVALUATED일 때만 총점과 등급 |
| `competency_scores` | evaluation_id, seq, competency_id, competency_name, weight, score(역량 평균), question_count | score 1–5 CHECK 제약 |
| `evaluation_questions` | evaluation_id, seq, question_id, competency_name, skipped, score, rationale, feedback, improved_answer | (evaluation_id, seq) 유일, score 1–5, 텍스트는 마스킹본 |
| `evaluation_strengths`, `evaluation_weaknesses` | evaluation_id, seq, text | 각 최대 3개, 마스킹본 |
| `share_links` | id, interview_id, user_id, token_hash, created_at, expires_at, revoked_at, view_count, last_viewed_at | 토큰(256비트, base64url 43자)은 SHA-256 해시로만 저장, token_hash 유일. 면접이나 회원을 지우면 함께 지워진다(ON DELETE CASCADE). 지우지 않고 무효로 만드는 경로는 `ShareLinkService.revokeAllForInterview`, `revokeAllForUser` |
| `llm_call_logs` | id, task, prompt_version, input_tokens, output_tokens, latency_ms, success, error_type, created_at | 본문 저장 안 함 |
| `daily_analysis_usage` | user_id, usage_date, used | (user_id, usage_date) 기본 키. 한국 시간 날짜, 공고나 이력서를 지워도 남고 탈퇴하면 지워진다 |
| `injection_events` | id, user_id, source, pattern_id, created_at | |
| `purge_runs` | id, trigger(SCHEDULED, MANUAL), started_at, finished_at, target_count, deleted_count | 파기 작업 실행마다 한 행 |

## 6. 프론트엔드 설계

### 6.1 화면과 경로

| 경로 | 화면 | 주요 상태 | 시나리오 |
|------|------|-----------|----------|
| `/` | 소개, 데모 로그인 버튼 | | S1 |
| `/signup`, `/login` | 가입, 로그인 | 입력 오류, 서버 오류 | S1 |
| `/dashboard` | 시작 순서, 점수 추이 (지난 면접 목록은 `/results`) | 빈 상태, 로딩, 오류 | S1, GRW |
| `/results` | 면접 결과 모아 보기(요약, 거르기, 리포트로 이동) | 기록 없음, 지운 공고 | GRW-03 |
| `/job-postings`, `/job-postings/new`, `/job-postings/[id]` | 공고 목록, 주소로 등록(읽지 못하면 본문 붙여 넣기), 원문 링크와 역량 보기 | 주소 검증, 읽기 실패, 분석 중 | S1 |
| `/resumes`, `/resumes/new`, `/resumes/[id]` | 이력서 목록, 업로드, 마스킹본과 부족 역량 | 파일 크기 오류, 추출 실패, 인젝션 경고 | S1, S4 |
| `/interviews/new` | 공고, 이력서, 질문 수 선택 | 이용권 부족(402), 진행 중 면접 있음(409) | S1 |
| `/interviews/[id]` | 면접 진행: 질문 스트리밍, 타이머, 답변 입력, 음성 답변 | 시간 초과, 연결 끊김, 실패(환불 안내) | S1, S2, S6 |
| `/interviews/[id]/report` | 리포트, 답변 지표, 공유 링크 관리 | 평가 중, 평가 실패(재평가) | S1, S3 |
| `/credits` | 잔액, 내역, 모의 충전 | 결제 실패 | CRD |
| `/share/[token]` | 공개 리포트 | 만료(410), 없음(404) | S3 |
| `/settings` | 데이터 삭제, 회원 탈퇴 | 확인 대화상자 | RET |
| `/admin` | 운영 대시보드 | 권한 없음(403) | S5 |

### 6.2 구조

| 위치 | 내용 |
|------|------|
| `src/app/` | 라우트와 레이아웃만. 로직은 `features`에 둔다 |
| `src/features/<모듈>/` | 화면 컴포넌트, 데이터 훅(TanStack Query), 폼 스키마(zod) |
| `src/lib/api/` | `openapi-typescript`로 생성한 타입 + `openapi-fetch` 클라이언트. 손으로 고치지 않는다 |
| `src/lib/errors.ts` | 오류 `code`를 화면 메시지로 바꾸는 표 |
| `src/test/msw/` | API 모킹 핸들러 (정상, 402, 409, 410, 429, 503 응답) |

### 6.2.0 알림 (REQ-NTF-01~03)

- 공고 분석, 이력서 추출, 평가가 끝나는 곳과 이용권 원장에 기록하는 곳이 `common.events.UserNotice`를 Spring 이벤트로 발행한다(모듈끼리 직접 참조하지 않는다, 가입 이벤트와 같은 방식). `notification` 모듈이 같은 트랜잭션에서 받아 `notifications`에 저장하고, 커밋 뒤 SSE `NOTIFICATION` 이벤트(resourceId가 알림 번호)를 보낸다.
- 문구는 저장하지 않고 종류, 대상 번호, 수량만 저장해 읽을 때 `NotificationText`가 만든다(개인정보를 담지 않음). 사용자가 지워지면 외래 키로, 내 데이터 삭제는 `UserDataService`가 함께 지운다.
- 화면은 머리말의 `NotificationCenter`가 종과 목록, 잠깐 뜨는 알림을 맡는다. 잠깐 뜨는 알림은 머리말의 흐림 효과가 fixed 위치의 기준이 되지 않게 body에 그린다(개발 기록 사례 33).

### 6.2.1 디자인 시스템 (ADR-018)

- 당근의 SEED Design(`@seed-design/react`, `@seed-design/css`, `@seed-design/tailwind4-theme`, Apache-2.0)을 쓴다. 규칙은 `frontend/DESIGN.md`에 있다.
- 색은 SEED 의미 토큰이다. `globals.css`가 우리 색 이름(page, surface, muted, line, primary, good, caution, danger, info)을 SEED 토큰에 연결하고, 브랜드 색은 당근 주황 대신 SEED의 파랑 팔레트로 바꾼다.
- 다크 모드는 html의 `data-seed-user-color-scheme`이 정한다. 첫 화면 전 스크립트와 전환 버튼(`features/layout/theme.ts`)이 저장한 테마나 운영체제 설정으로 이 값을 적고, Tailwind의 `dark:`도 같은 값을 본다.
- 버튼과 배지는 `lib/ui.ts`가 SEED 레시피 클래스로 만들고, 안내 상자는 `features/layout/Notice.tsx`(SEED Callout)를 쓴다. 더 필요한 부품은 SEED CLI가 `src/seed-design/ui`에 복사한다(고치지 않음, 린트 제외, LICENSE와 NOTICE 동봉).

### 6.3 인증과 요청 경로

- 브라우저는 항상 같은 출처(`https://<vercel 도메인>/api/**`)로 요청하고, Next.js의 `rewrites`가 Heroku 백엔드로 전달한다.
- 백엔드는 JWT를 `HttpOnly; Secure; SameSite=Lax` 쿠키로 내려준다. 자바스크립트는 토큰에 접근하지 않는다.
- 액세스 토큰(15분, `Path=/`)과 리프레시 토큰(14일, `Path=/api/auth`) 두 쿠키를 쓴다. `src/lib/auth-fetch.ts`가 401을 받으면 `/api/auth/refresh`를 한 번만 호출하고 원래 요청을 다시 보낸다(동시 401도 갱신 1회). 갱신이 실패하면 화면이 `/login`으로 보낸다. ([ADR-003](06-decisions.md#adr-003-같은-출처-프록시와-httponly-쿠키로-인증한다))
- SSE가 Vercel 프록시를 거칠 때 스트리밍이 끊기지 않는지는 배포 첫날 확인한다. 문제가 있으면 [ADR-003](06-decisions.md#adr-003-같은-출처-프록시와-httponly-쿠키로-인증한다)의 대안(짧은 수명의 SSE 전용 토큰으로 백엔드에 직접 연결)을 쓴다.

## 7. 배포

사람이 할 일(계정, 비밀 값 설정), 롤백, 배포 후 스모크 테스트, 자주 나는 오류는 [배포 안내](07-deploy.md)에 있다. 백엔드 배포는 `.github/workflows/deploy.yml`, 배포 후 확인은 `scripts/smoke.sh`가 한다.

### 7.1 구성

| 대상 | 방식 | 설정 |
|------|------|------|
| 프론트엔드 | Vercel Git 연동: `main` 병합 시 운영 배포, PR마다 미리보기 배포 | Root Directory = `frontend` |
| 백엔드 | GitHub Actions가 `main` 병합 후 CI 통과 시 Docker 이미지를 Heroku Container Registry에 올리고 릴리스 | `backend/Dockerfile`, Basic dyno 1개 |
| DB | Heroku Postgres Essential 플랜 | 앱 시작 시 Flyway가 마이그레이션 실행 |

### 7.2 Heroku 제약과 대응

| 제약 | 영향 | 대응 |
|------|------|------|
| 요청 첫 응답 30초 제한 | LLM 호출이 길면 H12 오류 | LLM 타임아웃 30초 미만으로 설정, 긴 작업은 SSE로 먼저 응답을 시작 |
| 스트리밍은 55초 동안 데이터가 없으면 끊김 | SSE 연결 끊김 | 15초마다 heartbeat 이벤트 전송 |
| 파일 시스템이 재시작 시 초기화됨 | 업로드 파일 유실 | 이력서 원본을 DB(`bytea`)에 저장 ([ADR-008](06-decisions.md#adr-008-이력서-원본은-db에-저장한다)) |
| dyno가 하루 한 번 재시작됨 | 메모리 세션 유실 | JWT 쿠키(무상태) 인증, 파기 작업은 멱등 |
| Eco dyno는 30분 무접속 시 잠듦 | 심사자 첫 접속이 매우 느림 | Basic dyno 사용 (잠들지 않음) |
| `DATABASE_URL`이 JDBC 형식이 아님 | 컨테이너 배포 시 직접 변환 필요 | 시작 시 `postgres://…`를 JDBC URL과 계정으로 변환하는 설정 클래스 (단위 테스트 대상), SSL 필수 |
| 포트는 `PORT` 환경변수로 지정됨 | | `server.port=${PORT:8080}` |

### 7.3 환경변수

| 이름 | 위치 | 설명 |
|------|------|------|
| `DATABASE_URL` | Heroku (자동) | Postgres 접속 정보 |
| `JWT_SECRET` | Heroku | JWT 서명 키 (32자 이상, 필수, 없으면 앱이 시작되지 않음) |
| `ADMIN_EMAILS` | Heroku | 운영자(ADMIN) 이메일, 쉼표 구분 |
| `ACCESS_TOKEN_TTL` | (선택) | 액세스 토큰 만료, 기본 `15m` (E2E는 `5s`) |
| `APP_AUTH_COOKIE_SECURE` | (선택) | 쿠키 Secure 속성, 기본 `true` (로컬 http 개발만 `false`) |
| `LLM_PROVIDER` | Heroku | `fake` 또는 `real` |
| `ANTHROPIC_API_KEY` | Heroku | Claude API 키 (`real`일 때만). `real`인데 없으면 시작 실패 |
| `LLM_DAILY_COST_LIMIT_USD` | (선택) | 서비스 전체 하루 추정 비용 상한, 기본 5(달러). 0이면 새 AI 작업을 모두 막는다 |
| `LLM_FAKE_SCENARIO` | 로컬, E2E | 가짜 LLM 시작 시나리오 (기본 `default`) |
| `PAYMENT_FAKE_CONTROL_ENABLED` | E2E만 | `true`면 `/api/test-support/payment/scenario`로 가짜 결제 대행사의 결과(승인, 거절, 시간 초과)를 바꾼다. 운영에서는 켜지 않는다(항상 승인) |
| `LLM_FAKE_CONTROL_ENABLED` | E2E만 | `true`면 `/api/test-support/llm/scenario`로 시나리오 전환. 운영에서는 켜지 않는다 |
| `APP_FRONTEND_ORIGIN` | Heroku | 허용할 프론트 출처 (CORS, Origin 검사) |
| `DEMO_ACCOUNT_ENABLED` | Heroku | 데모 로그인 허용 여부 |
| `BACKEND_URL` | Vercel | Next.js rewrites 대상 (Heroku 앱 주소) |
| `PROXY_SECRET` | Heroku, Vercel | 로그인과 가입 횟수 제한에 쓰는 접속자 IP를 믿기 위한 공유 비밀 값(REQ-AUTH-06). 양쪽이 같아야 한다 |
| `SIGNUP_LIMIT_PER_IP` | E2E만 | 같은 IP의 1시간 가입 상한, 기본 5 |
| `HEROKU_API_KEY` | GitHub Secrets | 배포용 |
| `HEROKU_APP_NAME` | GitHub Variables | 배포할 Heroku 앱 이름 |
| `FRONTEND_URL` | GitHub Variables | Vercel 운영 주소. 배포 후 스모크 테스트 대상 |

LLM 정책 값(모델, 타임아웃, 재시도, 백오프, 스키마 재요청, 작업별 effort, max_tokens)은 `application.yml`의 `app.llm.*` 한 곳에 있다.

AI 사용량 상한(사용자당 하루 분석 20회, 서비스 전체 하루 5달러)은 `app.llm-usage.*` 한 곳에 있다. 새 AI 작업을 받는 서비스는 작업을 저장하기 전에 `llm.application.AiUsageLimiter`의 `consumeAnalysis`(분석)나 `requireBudget`(면접 시작)을 부른다(REQ-LLM-08, ADR-019).

비동기 실행 정책 값(작업 스레드 수, 오래 멈춘 작업 기준 5분, SSE heartbeat 15초)은 `app.async.*` 한 곳에 있다.

면접 정책 값(꼬리 질문 2회, 제한 시간 180초, 답변 3,000자, 만료 24시간, 하루 시작 10회와 날짜 기준 시간대)은 `app.interview.*` 한 곳에 있다.

로그인과 가입 횟수 제한 값은 `app.auth-throttle.*` 한 곳에 있다.

저장소에는 `backend/.env.example`, `frontend/.env.example`만 둔다.

## 8. 관측과 운영

| 항목 | 방법 |
|------|------|
| 상태 확인 | `GET /api/health` (Spring Actuator), 배포 후 `deploy.yml`이 `scripts/smoke.sh`로 확인 |
| 로그 | 구조화된 JSON 로그, 요청 ID 포함. 개인정보, 답변 원문은 로그에 남기지 않음 |
| 운영 지표 | `users`(가입 수만), `interviews`, `evaluations`, `llm_call_logs`, `injection_events`, `purge_runs`를 `admin.infra.AdminMetricsQueries`가 집계해 `/admin`에 표시. 추정 비용은 `app.admin.pricing`의 모델별 백만 토큰 단가(출처: Anthropic 공식 가격 문서, 확인 날짜를 설정에 적음)로 계산하고 캐시, 배치 할인은 반영하지 않는다. 단가가 없는 모델(가짜 LLM)은 0원으로 따로 센다. 프롬프트 버전별 평균 점수는 `evaluations.prompt_version`(채점 프롬프트 버전)으로 묶는다 |
| 파기 작업 | Spring `@Scheduled`로 1시간마다 실행, 멱등. 운영자가 수동 실행 가능 |
