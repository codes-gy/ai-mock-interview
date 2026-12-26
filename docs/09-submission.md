# 제출 문서

| 항목 | 내용 |
|------|------|
| 작성일 | 2026-12-04 |
| 기준 커밋 | main `ec48107` (수치는 모두 이 커밋에서 실제로 실행한 결과. 변이와 부하는 3.5절에 적은 시점의 값) |
| 서비스 주소, 구동 영상 | [README](../README.md) 맨 위 표 (배포 후 그 표에만 채운다) |
| 관련 문서 | [기획서](01-spec.md), [아키텍처 설계서](02-architecture.md), [테스트 전략](03-testing.md), [에이전트 작업 방식](04-agent-workflow.md), [개발 기록](05-dev-log.md), [기술 결정 기록](06-decisions.md), [배포 안내](07-deploy.md), [대응표](08-traceability.md) |

공모전 README 요구 항목을 빠짐없이 정리한 문서다. README는 입구이고, 자세한 내용과 근거는 여기에 둔다. 확인하지 못한 것은 확인하지 못했다고 적었다.

---

## 1. 서비스 소개

### 1.1 해결할 문제와 대상 사용자

| 문제 | 이 서비스의 접근 |
|------|------------------|
| 면접 연습 상대가 없다 | 언제든 혼자 실전처럼 질문받고 답한다. 답변에 따라 꼬리 질문이 이어진다 |
| 예상 질문이 내 공고, 내 경력과 맞지 않는다 | 공고에서 요구 역량을 뽑고, 이력서의 경험과 부족 역량, 지난 면접의 약한 역량으로 질문을 배분한다 |
| 피드백이 막연하다 | 역량별 1~5점과 근거 문장, 우리 코드가 계산한 총점과 등급, AI 없이 계산한 답변 지표(길이, 습관어, 수치 근거, STAR 누락) |
| 이력서를 AI에 넣기 불안하다 | LLM에 보내기 전에 개인정보를 가리고, 이력서 원본은 30일 뒤 파기, 탈퇴와 데이터 삭제를 바로 할 수 있다 |

| 사용자 | 목표 |
|--------|------|
| 지원자 (신입, 1~7년 차 이직 준비자) | 지원할 공고에 맞춘 면접 연습, 약점 파악과 개선 |
| 리포트 열람자 (멘토, 스터디원) | 공유 링크로 로그인 없이 결과를 보고 조언 |
| 운영자 | 사용량, LLM 비용, 오류율, 보안 지표 확인 |

### 1.2 핵심 기능과 완료 조건

요구사항은 17개 모듈, 85개(사용자 요청으로 Issue #83에서 REQ-CRD-06, 07, ADR-016에서 REQ-RES-05, 알림 REQ-NTF-01~03과 결과 화면 REQ-GRW-03, 배포 전 보완으로 REQ-LLM-08과 REQ-AUTH-06 추가 등)이고 각각 [정상], [실패], [경계] 완료 조건이 있다([기획서](01-spec.md) 6장). 정책 값(이용권 3개, 질문 3~10개, 꼬리 질문 2회, 제한 시간 180초 등)은 기획서 7장에 모여 있고 코드도 설정 한 곳에서 읽는다.

| 우선순위 | 모듈 | 상태 |
|----------|------|------|
| P0 | AUTH 회원과 인증, JD 공고 분석과 질문 생성, ITV 면접 세션, EVAL 평가와 리포트, LLM 연동 안정성, PII 개인정보 마스킹, INJ 프롬프트 인젝션 방어 | 구현, 병합 |
| P1 | CRD 이용권, RES 이력서 기반 질문, ANA 답변 분석 지표, RT 실시간 응답, RET 보관과 파기 | 구현, 병합 |
| P2 | SHR 공유 링크, ADM 운영 대시보드, GRW 성장 추적, VOI 음성 면접 | 구현, 병합 |
| 추가 (사용자 요청) | CRD 운영자의 이용권 부여와 회수 (REQ-CRD-06, 07, Issue #83): 추가 전용 원장에 운영자 지급, 회수 기록을 더하고, 회수는 지갑 행 잠금 안에서 잔액을 확인한다. 운영 대시보드의 이용권 관리 화면 | 구현 |

### 1.3 주요 시나리오와 검증

| ID | 시나리오 | E2E (`e2e/tests/`) |
|----|----------|--------------------|
| S1 | 가입, 공고, 이력서, 면접 시작(이용권 1개 차감), 질문과 꼬리 질문, 이어하기, 리포트와 답변 지표 | `job-postings.spec.ts`, `resumes.spec.ts`, `interview.spec.ts` |
| S2 | 질문 생성 최종 실패 시 면접 FAILED와 이용권 환불, 꼬리 질문 실패 시 면접 계속 | `interview.spec.ts` |
| S3 | 공유 링크를 만들어 로그인 없이 열람, 취소 후 열리지 않음 | `interview.spec.ts` "[S3]..." |
| S4 | 공고, 이력서, 답변 속 지시문 탐지와 무력화, 근거 없는 만점은 출력 검사가 거부하고 재채점 | `job-postings.spec.ts`, `resumes.spec.ts`, `interview.spec.ts` |
| S5 | 운영자는 대시보드에서 일별 지표를 보고, 일반 사용자는 볼 수 없음 | `interview.spec.ts` "[S5][REQ-ADM-01]..." |
| S6 | 음성 답변 중 인식 실패, 권한 거부, 미지원이면 텍스트 입력으로 전환 | `voice.spec.ts` (한계는 3.6절) |

### 1.4 사용 방법과 테스트 계정

- 서비스 주소: README 맨 위 표 (배포 후 추가)
- 테스트 계정: 첫 화면의 "데모 계정으로 바로 시작" 버튼. 가입 없이 공용 데모 계정(`demo@mock-interview.app`)으로 로그인된다. 비밀번호 로그인은 막혀 있고 이 버튼으로만 들어간다(REQ-AUTH-05)
- 데모 계정은 가짜 LLM(작업별로 정해 둔 응답)으로 동작하고, 화면에 "데모 계정입니다" 안내가 보인다. 여러 심사자가 함께 쓰므로 다른 사람의 진행 중 면접이나 이용권 소진으로 막히면 가입해서 쓴다(가입 시 이용권 3개). 데모 계정은 탈퇴할 수 없다
- 사용 순서: 공고 등록(본문 50자 이상) 후 역량 분석 완료 대기, (선택) 이력서 업로드, 면접 시작(질문 수 3~10), 답변(빈 답변은 건너뛰기, 음성 답변 가능), 리포트 확인, 공유 링크 생성, 대시보드의 점수 추이, 설정의 데이터 삭제와 탈퇴
- 운영 대시보드(`/admin`)는 `ADMIN_EMAILS`에 등록한 이메일로 가입한 계정만 쓸 수 있다. 일반 사용자는 403

### 1.5 알려진 제한 사항

Issue #24에 쌓인 항목을 모두 옮겼다.

| 영역 | 제한 사항 | 근거 |
|------|-----------|------|
| 데모 | 데모 계정은 여러 심사자가 함께 쓰는 공용 계정이다. 이용권이 바닥나거나 다른 사람의 진행 중 면접 때문에 막히면 가입해서 쓴다 | 사용자 결정 |
| 비용 | 공고와 이력서 분석은 이용권을 차감하지 않고 사용자당 하루 20회로 막는다. 서비스 전체는 하루 추정 5달러에서 새 작업을 멈춘다. 이미 받은 작업은 끝까지 가므로 조금 넘을 수 있고, 시간 초과로 토큰 수를 받지 못한 호출은 비용에 들어가지 않는다 | 사용자 결정, ADR-019 |
| 이용권 | 이용권 내역 조회에는 페이지 나눔이 없다 | |
| 마스킹 | 이력서 속 제3자 이름은 가리지 못한다 | PR #36 |
| 마스킹 | 주민등록번호는 하이픈이 없어도 생년월일(월 01~12, 일 01~31)과 성별 자리를 확인해 가린다. 규칙이 우연히 맞는 다른 13자리 숫자도 가려질 수 있다 | 사용자 결정, #100 |
| 마스킹 | 시군구가 없는 주소(예: 세종시)는 가리지 못한다 | PR #36 |
| 마스킹 | 두 글자 이름은 다른 낱말 안에서도 가려질 수 있다(덜 가리는 것보다 더 가리는 쪽을 택함) | PR #36 |
| 마스킹 | 콜론 없는 이름 라벨은 이름 항목으로 보지 않는다. 직무, 역량 이름 같은 작업 매개변수는 마스킹을 거치지 않는다 | PR #36 |
| 배포 | SSE가 Vercel 프록시를 거쳐도 끊기지 않는지는 배포 후 확인한다 | ADR-003 (검증 필요) |
| 인증 | 로그인과 가입 횟수는 서버 메모리에 기록해 재시작하면 비워진다. IP를 바꿔 가며 나눠 시도하는 공격은 막지 못한다. 같은 공유기를 쓰는 사람들은 가입 제한(1시간 5개)을 함께 쓴다 | 사용자 결정, ADR-003 |
| 공유 | 공유 토큰은 해시만 저장하므로 링크는 만든 직후 한 번만 복사할 수 있다. 다시 보려면 새 링크를 만든다 | PR #68, 사용자 결정으로 유지 |
| 공유 | 공유 리포트에는 공고 본문을 넣지 않는다(역량 이름과 점수, 질문별 피드백만). 면접 하나에 만들 수 있는 링크 개수에는 상한이 없다 | PR #68 |
| 실시간 | 질문, 꼬리 질문, 피드백은 생성과 출력 검사, 마스킹을 마치고 저장된 뒤 조각으로 나눠 보여 준다. 실제 생성 대기 시간은 줄지 않고, 생성 중에는 "만드는 중" 안내가 보인다 | ADR-013, PR #71 |
| 실시간 | 리포트의 점진 표시는 채점 중인 리포트를 열어 둔 경우에만 보인다. 평가가 끝난 뒤 들어오면 전체 피드백이 바로 보인다 | PR #71 |
| 음성 | 음성 답변은 Web Speech API를 쓰므로 Chrome, Edge 같은 Chromium 계열에서만 동작한다. 지원하지 않는 브라우저는 텍스트로 답하고 이유를 안내한다 | PR #75 |
| 음성 | 질문 읽어 주기는 기본으로 꺼져 있고, 켠 설정은 그 브라우저에만 기억된다 | PR #75, 사용자 결정 |
| 음성 | 실제 말소리 인식과 실제 권한 거부 대화상자는 자동 테스트로 확인하지 못했다. 배포 후 Chrome에서 수동으로 점검한다 | 3.6절 |
| 성장 | 약한 역량은 최근 3회 평균을 소수 둘째 자리에서 반올림해 3.00 미만일 때로 본다. 이력서가 있는 3문항 면접은 이력서 배분이 먼저라 약한 역량 자리가 없을 수 있다 | PR #70 |
| 운영 | 운영 대시보드의 추정 비용은 캐시와 배치 할인을 반영하지 않고, 단가는 2026-12-04 기준 공식 가격을 설정값으로 둔다 | PR #73 |
| 브라우저 | E2E는 Chromium만 실행한다 | 테스트 전략 10장 |

### 1.6 개인정보 안내

- 이력서, 공고, 답변의 개인정보(이름, 전화번호, 이메일, 주민등록번호, 주소 등)는 LLM에 보내기 전에 가린다. 리포트, 공유 화면, 로그에도 가린 값만 남는다(PII 모듈, 1.5절의 한계 참고)
- 이력서 원본(파일과 원문)은 업로드 후 30일이 지나면 자동으로 지운다. 가린 내용과 추출한 경험은 남는다
- 설정 화면에서 내 데이터 전체 삭제와 회원 탈퇴를 바로 할 수 있다. 탈퇴하면 계정과 모든 데이터를 지우고 이용권 원장은 개인을 알 수 없게 바꿔 남긴다
- 음성 면접은 브라우저의 음성 인식을 쓴다. Chrome에서는 말소리가 Google 서버로 전송되어 텍스트로 바뀐다. 우리 서버는 변환된 텍스트만 받고 마스킹을 거친다. 음성이 걱정되면 텍스트 입력을 쓰면 된다. 질문 읽어 주기는 기본으로 꺼져 있다

---

## 2. 실행 환경

### 2.1 런타임과 주요 도구 버전

설정 파일(`backend/build.gradle.kts`, `backend/gradle/wrapper/gradle-wrapper.properties`, `frontend/package.json`, `e2e/package.json`, `docker-compose.yml`)에서 확인한 값이다.

| 구분 | 도구 | 버전 |
|------|------|------|
| 백엔드 | JDK | 17 (Gradle toolchain) |
| | Kotlin | 2.4.21 |
| | Spring Boot | 4.2.0 (Web MVC, Validation, Security, Data JPA, Flyway, Actuator) |
| | Gradle | 9.9.3 (wrapper) |
| | springdoc-openapi | 3.2.1 |
| 프론트 | Node.js | 24.15 이상 (`engines`), CI는 24 |
| | Next.js | 16.5.0 (App Router) |
| | React | 19.3.1 |
| | TypeScript | 5 |
| | Tailwind CSS | 4.3.3 |
| | openapi-fetch, openapi-typescript | 0.17, 7.13 |
| DB | PostgreSQL | 17 (`postgres:17-alpine`, 로컬, E2E, 통합 테스트 모두 같은 이미지) |
| 테스트 | JUnit 5, Kotest assertions와 property | Kotest 6.2.7 |
| | MockK, ArchUnit | 1.14.13, 1.5.1 |
| | Testcontainers | Spring Boot 4.2.0 관리 버전 |
| | Vitest, @vitest/coverage-v8, MSW, Testing Library | 5.1, 5.1, 3.0, 16.3 |
| | Playwright | 1.65.2 (Chromium) |
| | PIT, k6 | 1.30.2 (Gradle 플러그인 1.19.0), 1.0.0 (`grafana/k6` Docker 이미지) |
| 필요 환경 | Docker | 통합 테스트(Testcontainers), E2E, 로컬 DB |

### 2.2 의존성 설치

```bash
# 백엔드: Gradle wrapper가 의존성을 내려받는다
cd backend && ./gradlew testClasses

# 프론트
cd frontend && npm ci

# E2E (Chromium 포함)
cd e2e && npm ci && npx playwright install chromium
```

### 2.3 환경변수

예시 파일: [backend/.env.example](../backend/.env.example), [frontend/.env.example](../frontend/.env.example). 로컬은 기본값만으로 동작하고, 실제 비밀 값은 커밋하지 않는 `.env`나 배포 환경에만 넣는다. 전체 목록은 [아키텍처 설계서 7.3절](02-architecture.md#73-환경변수)에 있다.

| 이름 | 로컬 기본값 | 설명 |
|------|-------------|------|
| `SPRING_DATASOURCE_URL`, `_USERNAME`, `_PASSWORD` | `jdbc:postgresql://localhost:5433/mockinterview`, `mock`, `mock` | docker compose DB. Heroku는 `DATABASE_URL`을 자동으로 넣고 앱이 JDBC 형식으로 바꾼다 |
| `LLM_PROVIDER` | `fake` | `fake`(가짜 LLM) 또는 `real`(Claude API, 모델 `claude-opus-5-5`). 데모 계정은 `real`이어도 가짜 LLM |
| `ANTHROPIC_API_KEY` | 없음 | `real`일 때만 필요. 없으면 시작하지 않는다 |
| `JWT_SECRET` | local 프로필이 로컬 전용 값을 채움 | 32자 이상, 운영 필수 |
| `APP_AUTH_COOKIE_SECURE` | local 프로필은 `false` | 운영은 `true` |
| `DEMO_ACCOUNT_ENABLED` | local 프로필은 `true` | 데모 로그인 허용 |
| `ADMIN_EMAILS` | 빈 값 | 운영자 이메일, 쉼표 구분 |
| `APP_FRONTEND_ORIGIN` | `http://localhost:3000` | 허용할 프론트 출처 (Origin 검사) |
| `BACKEND_URL` (프론트) | `http://localhost:8080` | Next.js가 `/api/**`를 전달할 백엔드 주소 |
| `PROXY_SECRET` (백엔드, 프론트) | local 프로필만 백엔드 기본값, 그 밖에는 필수 | 접속자 IP를 믿을 수 있는 요청인지 확인하는 값. 운영에서는 양쪽에 같은 값을 넣는다 |
| `LLM_FAKE_CONTROL_ENABLED`, `PAYMENT_FAKE_CONTROL_ENABLED` | `false` | E2E 전용 시나리오 전환 API. 운영에서는 켜지 않는다 |

### 2.4 DB 준비와 마이그레이션

- `docker compose up -d --wait db`로 PostgreSQL 17을 포트 5433에 띄운다
- 마이그레이션은 백엔드가 시작할 때 Flyway가 자동으로 적용한다(`backend/src/main/resources/db/migration`, 파일 이름 `V<yyyyMMdd_HHmm>__<설명>.sql`). 병합된 마이그레이션은 고치지 않는다
- 운영(Heroku Postgres)도 앱 시작 시 같은 방식으로 적용된다

### 2.5 테스트 데이터 생성과 초기화

| 대상 | 방법 |
|------|------|
| 데모 계정 | 백엔드가 시작할 때(`DEMO_ACCOUNT_ENABLED=true`) 없으면 만든다(멱등). 일반 가입과 같은 이용권 3개를 받는다 |
| 로컬 직접 사용 | 화면에서 가입하거나 데모 버튼을 누른다. 미리 넣는 시드 스크립트는 없다 |
| 백엔드 통합 테스트 | Testcontainers PostgreSQL 하나를 공유하고 테스트마다 모든 테이블을 비운다. 시각은 고정된 `MutableClock` |
| E2E | 테스트마다 새 사용자(`e2e+<uuid>@example.test`)를 만든다. LLM과 결제 결과는 가짜 구현의 시나리오 전환 API로 정한다 |
| 로컬 DB 초기화 | `docker compose down -v`로 볼륨까지 지운 뒤 다시 띄우면 마이그레이션부터 새로 적용된다 |
| E2E DB | `scripts/e2e.sh`가 작업 폴더마다 다른 compose 프로젝트와 포트로 띄우고 끝나면 지운다(`KEEP_UP=1`이면 남김) |

### 2.6 서비스 시작과 종료

```bash
scripts/run-local.sh [--real] [--reset]                                      # 한 번에 띄우기, Ctrl+C로 종료 (DB는 남김)
# 또는 따로:
docker compose up -d --wait db                                               # DB
cd backend && ./gradlew bootRun --args='--spring.profiles.active=local'     # 백엔드 :8080
cd frontend && npm run dev                                                   # 프론트 :3000
# 운영과 같은 빌드로 보려면: cd frontend && npm run build && npm start
# 종료: 백엔드, 프론트는 Ctrl+C, DB는 docker compose down (데이터까지 지우려면 -v)
```

배포(Vercel, Heroku)와 사람이 할 일, 롤백은 [배포 안내](07-deploy.md)에 있다.

### 2.7 사용한 오픈소스와 직접 구현 범위

공모전 유의 사항에 따라 출처와 직접 구현한 범위를 적는다. 외부 코드를 복사해 넣은 곳은 SEED 부품 5개(`frontend/src/seed-design`, 아래 표)뿐이고, 나머지는 라이브러리를 의존성으로 쓴다. 서비스 로직, 테스트, 스크립트, 워크플로는 모두 이 저장소에서 에이전트가 작성했다.

| 라이브러리 | 용도 | 직접 구현한 것 |
|------------|------|----------------|
| Spring Boot, Spring Security, Data JPA, Flyway | 웹, 인증 필터, 영속성, 마이그레이션 | JWT 쿠키 인증과 리프레시 토큰 회전, 재사용 탐지와 10초 유예, 모듈 경계, 상태 머신, 이용권 원장 |
| springdoc-openapi, openapi-typescript, openapi-fetch | API 문서와 프론트 타입 생성 | 계약 검사 스크립트 `scripts/openapi.mjs` |
| Anthropic Claude API (HTTP) | 실제 LLM | `LlmGateway`(마스킹, 인젝션 검사, 스키마 검증, 출력 검사, 재시도, 기록), 가짜 LLM, Claude 클라이언트 |
| Next.js, React, Tailwind CSS | 화면 | 모든 화면과 훅, SSE 구독, 조각 텍스트 표시, 음성 엔진 래퍼 |
| 당근 SEED Design (`@seed-design/css` 3.6.0, `@seed-design/react` 3.6.0, `@seed-design/tailwind4-theme` 3.3.0), Apache License 2.0, [github.com/daangn/seed-design](https://github.com/daangn/seed-design) | 색과 글자 토큰, 버튼, 배지, 안내 상자(Callout) | 부품 5개(action-button, badge, callout, loading-indicator, progress-circle)는 SEED CLI(`seed-design.json`)로 `frontend/src/seed-design/ui`에 복사했고 고치지 않았다. 라이선스와 고지는 같은 폴더의 `LICENSE`, `NOTICE`. 이 저장소에서 쓴 것은 토큰을 서비스 색 이름에 잇는 `globals.css`, 버튼과 배지 클래스 함수(`lib/ui.ts`), 디자인 규칙(`frontend/DESIGN.md`, ADR-018)이다. 당근 로고와 상호 같은 브랜드 리소스는 쓰지 않았다 |
| lucide-react 1.73.0 (ISC) | 아이콘 | 아이콘 고르기와 배치만 |
| Pretendard 1.3.9 (SIL Open Font License 1.1) | 화면 글꼴 | 자주 쓰는 글자만 남긴 변형본을 만드는 스크립트(`scripts/fonts/subset_pretendard.py`) |
| Web Speech API (브라우저 내장) | 음성 인식, 합성 | 권한 확인, 실패 분류, 텍스트 전환, 읽어 주기 설정 |
| 테스트 도구 (2.1절) | 테스트 실행 | 모든 테스트, 가짜 LLM과 가짜 결제 시나리오, 대응표 생성, 부하 시나리오 |

개인정보 마스킹 규칙, 인젝션 탐지 규칙과 공격, 정상 문장 세트, 답변 지표(습관어, STAR) 계산은 외부 라이브러리 없이 직접 구현했다.

---

## 3. 테스트와 검증

### 3.1 명령

| 목적 | 명령 |
|------|------|
| 전체 검증 (에이전트의 완료 조건) | `scripts/verify.sh`: 문구 규칙, 백엔드 단위, 아키텍처, 통합, API 계약, 프론트 lint, 타입, 테스트, 커버리지, 빌드 |
| 전체 검증 + E2E | `scripts/verify.sh --e2e` |
| 백엔드 단위 + 아키텍처 | `cd backend && ./gradlew test` |
| 백엔드 통합 (Docker 필요) | `cd backend && ./gradlew integrationTest` |
| 백엔드 커버리지 | 위 두 작업이 만든다: `backend/build/reports/jacoco/test/html/index.html` |
| 프론트 테스트, 커버리지 | `cd frontend && npm test`, `npm run test:coverage` (`frontend/coverage/index.html`) |
| E2E | `scripts/e2e.sh` (로그 `e2e/.logs/`) |
| 변이 | `cd backend && ./gradlew pitest` (Windows는 영문 경로에서), CI는 `gh workflow run mutation.yml` |
| 부하 | `KEEP_UP=1 scripts/e2e.sh` 후 `scripts/load.sh http://localhost:<백엔드 포트>` |
| 대응표 | `python scripts/traceability.py` (`--check`는 최신인지 확인만) |
| 문구 규칙 | `python scripts/text/plain_text.py repo` |

### 3.2 테스트 결과

2026-12-08, main `2245497`(PR #94 병합)의 GitHub Actions CI [48046510878](https://github.com/codes-gy/ai-mock-interview/actions/runs/48046510878) 결과다. 백엔드 개수는 CI 산출물 `backend-reports`의 JUnit XML에서, 프론트 개수는 같은 커밋에서 로컬로 `npm test`를 실행해 셌다.

| 계층 | 도구 | 테스트 수 | 결과 |
|------|------|---:|------|
| 백엔드 단위 + 아키텍처 + 속성 기반 | JUnit 5, Kotest, MockK, ArchUnit | 834 (55개 클래스) | 실패 0, 건너뜀 0 |
| 백엔드 통합 (API에서 실제 PostgreSQL까지, 동시성 포함) | Spring Boot Test, MockMvc, Testcontainers | 370 (40개 클래스) | 실패 0, 건너뜀 0 |
| 프론트 컴포넌트 | Vitest, Testing Library, MSW | 253 (28개 파일) | 실패 0 |
| E2E | Playwright (Chromium, 실제 Next.js + Spring + PostgreSQL, 가짜 LLM) | 41 | 실패 0 |
| API 계약 | OpenAPI 스냅샷 비교, 생성 타입으로 프론트 컴파일 | 1 검사 | 통과 |

이 실행에서 backend, frontend, contract, e2e 4개 검사가 모두 success였다. 처음 결과(2026-12-04 `ec48107`, 백엔드 단위 735, 통합 334, 프론트 175, E2E 35)에서 늘어난 것은 공고 주소 읽기, 이력서 원본 보기, 알림, 면접 결과 화면을 더하면서 쓴 테스트다.

### 3.3 요구사항별 테스트 대응표

[docs/08-traceability.md](08-traceability.md)는 테스트 이름의 REQ-ID로 `python scripts/traceability.py`가 만든다(위 커밋에서 다시 생성해 최신임을 확인).

| 항목 | 값 |
|------|-----|
| 요구사항 | 85개 (배포 전 보완 반영 후 다시 생성) |
| 테스트가 있는 요구사항 | 85개 |
| 테스트가 없는 요구사항 | 0개 |
| 구현됐는데 테스트가 없는 요구사항 | 0개 |
| 요구사항에 연결된 테스트 이름 | 단위 388, 통합 429, 프론트 250, E2E 61 (한 테스트가 여러 요구사항을 검증하면 각각에 셈) |
| 기획서에 없는 REQ-ID를 쓴 테스트 | 0개 |

요구사항과 무관한 기술 테스트는 `TECH`로 시작해 대응표에서 빠진다. 그래서 위 테스트 이름 수는 3.2절의 실행 개수와 다르다.

### 3.4 커버리지

| 대상 | 도구 | 측정 범위 | 제외와 사유 | 결과 |
|------|------|-----------|-------------|------|
| 백엔드 | JaCoCo (단위 + 통합 합산) | `backend/src/main/kotlin` | `**/config/**`, `*Application*`, `**/dto/**`, `api/*Request*`, `api/*Response*` (설정과 요청, 응답 모양뿐이고 로직이 없음) | 라인 95.5% (4,520 / 4,732), 분기 80.6% (1,773 / 2,200), 명령어 92.8%, 메서드 92.5% (위 CI 실행) |
| 프론트 | Vitest v8 | `frontend/src/**/*.{ts,tsx}` | `src/lib/api/schema.d.ts`(생성 코드), `src/seed-design/**`(복사해 온 SEED 부품, 2.7절), `src/app/**/layout.tsx`, `src/test/**`, 테스트 파일 | 라인 90.0% (1,522 / 1,691), 분기 86.2% (1,206 / 1,399), 함수 88.4%, 구문 88.5% (`2245497`에서 로컬 측정) |

최소 커버리지는 강제하지 않는다. 숫자보다 "이 테스트가 어떤 잘못된 구현을 잡는가"를 기준으로 썼고(테스트 전략 1장), 그것을 결함 주입(5.3절)과 변이 테스트로 확인했다. CI는 매 실행의 단계 요약에 두 커버리지를 남기고 리포트를 산출물로 올린다.

### 3.5 변이 테스트와 부하 테스트

변이 테스트 (PIT, 백엔드 `domain` 패키지, 단위 테스트만). CI mutation 워크플로로 측정했다.

| 시점 | 변이 | 제거 | 생존 | 테스트 없음 | 변이 점수 | 도달한 변이 중 제거 | 실행 |
|------|---:|---:|---:|---:|---:|---:|------|
| 보강 전 (main `82e4ce1`) | 783 | 391 | 102 | 290 | 49.9% | 79.3% | [47315854972](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315854972) |
| 보강 후 (#50, PR #63) | 783 | 400 | 96 | 287 | 51.1% | 80.6% | [47316901026](https://github.com/codes-gy/ai-mock-interview/actions/runs/47316901026) |

테스트 없음의 대부분은 통합 테스트로만 검증하는 JPA 엔티티다. 살아남은 변이를 분석해 마스킹, 인젝션 탐지, 면접 규칙 테스트를 보강했고 남은 것은 동등 변이로 판단했다(테스트 전략 11.2절). 이후 추가된 domain 코드(공유, 운영 대시보드, 성장 관련)에 대해서는 다시 측정하지 않았다.

부하 테스트 (k6, `load/interview-start.js`). 사용자마다 이용권 3개와 분석된 공고를 준비하고, 모든 사용자가 같은 순간에 면접 시작을 5번씩 보낸다. 로컬 서버(가짜 LLM, PostgreSQL 컨테이너)에서 측정했다.

| 사용자 x 동시 요청 | 시작 요청 | 성공 | 409 | 그 외 | 이용권 불일치 | p95 | 최대 |
|------|---:|---:|---:|---:|---:|---:|---:|
| 20 x 5 | 100 | 20 | 80 | 0 | 0 | 302ms | 357ms |
| 50 x 5 | 250 | 50 | 200 | 0 | 0 | 625ms | 894ms |

이 측정은 #23(PR #49) 시점의 결과이고 최신 main에서 다시 돌리지 않았다. 운영 환경(Heroku)에서의 부하는 측정하지 않았다.

### 3.6 미검증 영역과 알려진 한계

| 영역 | 이유 | 보완 |
|------|------|------|
| 실제 LLM(Claude) 응답 품질 | 비결정적이고 비용이 든다. 모든 자동 테스트는 가짜 LLM으로 돈다 | 출력 스키마, 출력 검사(근거 없는 만점, 프롬프트 유출)로 형식만 보장. 실제 키로 한 수동 점검 기록은 없다 |
| 실제 말소리 인식, 권한 거부 대화상자, 읽어 주기 소리 | Playwright의 Chromium에는 인식 서비스가 없고, 헤드리스 Chromium은 가짜 마이크 권한 요청을 거부하게 만들 수 없었다 | 가짜 엔진으로 프론트 테스트 11개, E2E S6 3개(미지원, 실제 Chromium의 인식 실패, 거부는 `NotAllowedError`를 흉내). 배포 후 Chrome에서 수동 점검 |
| Vercel, Heroku 운영 환경 동작 (특히 프록시 경유 SSE) | 아직 배포하지 않았다 | 배포 후 `scripts/smoke.sh`(헬스 체크, 프록시 경유 SSE) |
| Chromium 외 브라우저 | 기간 제약 | 알려진 제한 사항 |
| 이력서 속 제3자 이름 마스킹 | 패턴으로 판별할 수 없다 | 알려진 제한 사항 |

### 3.7 CI 설정과 결과 확인

| 항목 | 내용 |
|------|------|
| 설정 위치 | [.github/workflows/ci.yml](../.github/workflows/ci.yml) (PR, main push), [deploy.yml](../.github/workflows/deploy.yml) (main CI 성공 후 배포), [mutation.yml](../.github/workflows/mutation.yml) (수동 변이 테스트) |
| 필수 검사 4개 | `backend`(컴파일, 단위, 아키텍처, 통합, JaCoCo), `frontend`(문구 규칙, lint, 타입, 테스트, 커버리지, 빌드), `contract`(OpenAPI 스냅샷, 생성 타입 컴파일), `e2e`(docker compose 전체와 Playwright) |
| 중복 실행 방지 | 같은 PR에 새 커밋이 오면 이전 실행을 취소(`concurrency`, `cancel-in-progress`). 배포는 한 번에 하나, 진행 중인 배포는 취소하지 않는다 |
| 결과 확인 | [Actions](https://github.com/codes-gy/ai-mock-interview/actions), 각 PR의 Checks 탭, 실행 요약에 백엔드와 프론트 커버리지 표, 실패 시 Playwright 추적과 테스트 리포트 산출물. 로컬에서는 `gh run view <id> --log-failed` |

브랜치 보호 규칙 (`gh api repos/codes-gy/ai-mock-interview/branches/main/protection`, 2026-12-04 조회, 2026-12-09 다시 조회해 같음을 확인)

| 설정 | 값 | 의미 |
|------|-----|------|
| `required_status_checks.contexts` | backend, frontend, contract, e2e | 4개가 모두 성공해야 병합할 수 있다 |
| `required_status_checks.strict` | true | PR 브랜치가 최신 main을 반영해야 한다 |
| `enforce_admins` | true | 저장소 관리자도 예외 없다 |
| `required_pull_request_reviews` | 승인 0명, `dismiss_stale_reviews` true | main에는 PR로만 들어간다. 사람 승인 수는 강제하지 않는다 |
| `allow_force_pushes`, `allow_deletions` | false | main 강제 푸시와 삭제 금지 |

실제로 막힌 기록: 결함 주입 PR 6개(#58~#61, #76, #77)가 모두 필수 검사 backend 실패로 병합할 수 없었다. #58~#61과 #76은 CI 직후 `mergeStateStatus: BLOCKED`, #77은 CI가 끝날 때 이미 main이 바뀌어 BEHIND로 보였다(5.3절). 병합 스크립트가 이전 커밋의 검사 결과를 통과로 잘못 읽었을 때도 이 규칙이 병합을 거부했다(사례 10).

---

## 4. 에이전트 개발 구조

### 4.1 사용한 에이전트와 도구

| 도구 | 역할 |
|------|------|
| Claude Code | 코디네이터 1개와 워커 여러 개. 기획서, 설계, Issue 작성, 구현, 테스트, 실패 분석, PR, 검토 |
| Orca | 워커 에이전트를 Issue마다 별도 git worktree로 띄워 병렬로 실행하고, 코디네이터와 워커가 `orca orchestration` 명령(작업 배정, 질문, 완료 보고)으로 주고받는다 |
| GitHub CLI (`gh`) | Issue, PR 생성과 조회, CI 결과와 실패 로그 조회, 브랜치 보호 확인 |
| GitHub Actions | CI(필수 검사 4개), 배포, 변이 테스트 |
| 저장소 스크립트 | `scripts/verify.sh`(완료 조건), `scripts/e2e.sh`, `scripts/traceability.py`, `scripts/text/plain_text.py`, `scripts/issues/create_from_spec.py`, `scripts/docs/md2pdf.py`, `scripts/openapi.mjs`, `scripts/load.sh`, `scripts/smoke.sh` |

### 4.2 작업 지침 파일

| 파일 | 내용 |
|------|------|
| [AGENTS.md](../AGENTS.md) | 에이전트가 매 작업마다 읽는 실행 요약: 먼저 읽을 문서, 구조, 명령표, 규칙 10개, 문구 규칙, 실패했을 때, 완료 조건, 사람에게 넘기는 조건, 작업 시작과 끝 |
| [CLAUDE.md](../CLAUDE.md) | `@AGENTS.md` 한 줄. Claude Code가 같은 지침을 읽게 한다 |
| [frontend/AGENTS.md](../frontend/AGENTS.md) | Next.js 16.5는 학습 데이터와 다를 수 있으니 `node_modules/next/dist/docs/`를 먼저 읽으라는 지침 (`next dev`가 생성) |
| [docs/04-agent-workflow.md](04-agent-workflow.md) | 사람이 읽는 설명서. 두 문서가 다르면 이 문서를 기준으로 AGENTS.md를 고친다 |
| `.github/ISSUE_TEMPLATE`, `pull_request_template.md` | Issue(요구사항 ID, 완료 조건)와 PR(관련 Issue, 요구사항별 테스트, 검증 결과, 테스트 변경 이유, 실패와 수정 과정) 양식 |

### 4.3 Issue에서 병합까지

| 단계 | 누가 | 하는 일 |
|------|------|---------|
| 1. 명세 | 사람, 코디네이터 | 사람이 주제와 범위(16개 모듈)를 정하고, 코디네이터가 기획서, 아키텍처, 테스트 전략, ADR을 쓴다 |
| 2. Issue | 코디네이터 | `scripts/issues/create_from_spec.py`가 기획서 표의 완료 조건을 체크리스트로 옮겨 Issue를 만든다. 작업 중 발견한 결함은 `[결함]` Issue로 따로 만든다 |
| 3. 배정 | 코디네이터 | Orca로 워커를 띄워 Issue와 결정 사항, 건드리지 말 영역을 전달한다 |
| 4. 착수 | 워커 | `agent:in-progress` 라벨(중복 착수 방지), `feat/<번호>-<요약>` 브랜치와 별도 worktree |
| 5. 테스트 먼저 | 워커 | 완료 조건마다 테스트를 쓰고 실패를 확인한 뒤 구현한다. 테스트 이름에 REQ-ID |
| 6. 검증 | 워커 | 관련 테스트, 같은 모듈, `scripts/verify.sh --e2e` 순서 |
| 7. PR | 워커 | 템플릿을 채운다(`Closes #n`). 정할 것이 있으면 질문하고 멈춘다 |
| 8. CI | GitHub Actions | 필수 검사 4개. 실패하면 워커가 4.4절 루프로 고친다 |
| 9. 검토, 병합 | 코디네이터 | PR 본문과 diff, CI 결과를 검토해 결정 사항을 전달하거나 병합한다. 병합하면 다른 PR이 충돌할 수 있어 워커에게 리베이스를 배정한다 |
| 10. 기록 | 워커 | 실제 결함은 개발 기록에, 알려진 제한 사항은 Issue #24 코멘트에 남긴다 |

### 4.4 실패 확인, 수정, 재검증과 작업 종료

[에이전트 작업 방식 4~6장](04-agent-workflow.md)과 AGENTS.md "실패했을 때"에 정한 대로 한다.

1. 로그를 읽는다: 로컬 출력이나 `gh run view <id> --log-failed`에서 테스트 이름, 기대값, 실제값
2. 원인을 분류한다: 구현 결함, 테스트 결함, 환경, 불안정한 테스트, 기획 모호
3. 고친 뒤 실패했던 테스트, 같은 모듈, `scripts/verify.sh` 순서로 다시 검증한다
4. 같은 실패를 3번 고쳐도 안 되면 멈추고 `needs-human` 라벨과 인계 양식으로 사람에게 넘긴다
5. 금지: 실패하는 테스트 삭제나 건너뛰기, 단언 약화, 근거 없는 기대값 변경, 재실행으로 우연히 통과시키기

작업 종료 조건은 완료 조건이 모두 테스트로 검증되고, `scripts/verify.sh`가 로컬에서 통과하고, 필수 CI 4개가 통과하고, PR 템플릿이 채워진 상태다. 워커는 병합하지 않고 결과(PR 번호, CI 결과, 요구사항별 완료 여부, 결함, 결정할 사항)를 코디네이터에게 보고하고 끝난다.

### 4.5 자동화의 시작 조건, 제한, 사람의 개입 지점

구현 에이전트는 사람이나 코디네이터가 배정할 때만 돈다. GitHub 이벤트로 도는 에이전트는 자동 리뷰 하나이고(PR #79, Secret 등록 후 병합 예정), 이벤트 기반 자동 수정(CI 실패 시 에이전트가 고치는 것)은 구현하지 않았다. 자동으로 도는 것과 개발 환경 개선은 아래와 같다.

| 자동화 | 시작 조건 | 재시도 제한, 중복 방지 | 사람의 개입 지점 |
|--------|-----------|------------------------|------------------|
| CI (`ci.yml`) | PR 생성과 갱신, main push, 수동 | 같은 PR의 이전 실행 취소 | 실패하면 병합 차단. 워커가 고치고, 3회 실패하면 사람에게 인계 |
| 배포 (`deploy.yml`) | main push의 CI 성공, 수동 | 한 번에 하나, 진행 중인 배포는 취소하지 않음. 설정(비밀 값)이 없으면 "배포 건너뜀: 설정 필요"로 끝남 | Heroku, Vercel 계정과 비밀 값 설정은 사람이 한다(배포 안내 2장) |
| 변이 테스트 (`mutation.yml`) | 수동 | | 결과를 보고 보강할 Issue를 정한다 (#50) |
| 자동 코드 리뷰 (`claude-review.yml`, `claude.yml`, PR #79) | PR 열기, push, Ready for review 때 Claude가 읽기 전용으로 리뷰. PR 댓글의 `@claude`로 다시 리뷰 | 초안, 포크 PR, `fault-injection` 라벨 PR 제외. PR당 하나만 실행하고 새 push가 오면 앞선 리뷰를 취소(`concurrency`). 자동 재시도 없음, 20분 제한. 필수 검사가 아니라 실패해도 병합을 막지 않음 | 사람이 Claude GitHub App 설치와 Secret(`CLAUDE_CODE_OAUTH_TOKEN`)을 등록해야 동작한다. 리뷰 결과를 보고 병합 여부는 코디네이터와 사람이 정한다. 실행 기록: Secret 등록 후 추가 |
| 코디네이터의 병합 스크립트 | 코디네이터가 PR 검토 후 실행 | 갱신된 head 커밋의 check run만 확인하고 `--match-head-commit`으로 커밋을 고정, PR 이벤트로 CI가 시작되지 않으면 같은 커밋을 workflow_dispatch로 직접 검사 (사례 10) | 브랜치 보호 규칙이 마지막에 막는다 |
| 작업 폴더별 E2E 격리 (`scripts/e2e.sh`) | E2E 실행 | 경로 해시로 compose 프로젝트와 포트를 나눠 병렬 워커끼리 DB를 지우지 않음, 포트가 쓰이면 바로 실패 (사례 5, 14) | |
| 문구 검사, 대응표 생성 | `verify.sh`, CI | | 대응표는 병렬 PR 충돌 때문에 CI에서 강제하지 않고 제출 전에 사람이 다시 생성을 확인한다 |

사람이 개입하는 곳은 다음과 같다: 범위와 기술 선택 같은 결정(6장), 비밀 값과 외부 서비스 설정, 결정이 필요한 질문에 대한 답, 3회 실패 인계, 배포와 영상 녹화.

### 4.6 사용한 외부 스킬

서드파티 스킬은 쓰지 않았다(Matt Pocock 스킬 미사용). 쓴 것은 도구에 기본으로 들어 있는 스킬과 안내이고, 둘 다 수정하지 않고 그대로 썼다.

| 스킬, 안내 | 출처 | 버전 | 수정 | 사용한 작업 |
|------------|------|------|------|-------------|
| claude-api 스킬 | Claude Code 기본 포함 | Claude Code 2.1.332 번들 | 없음 | 코디네이터가 Issue #4(Claude API 연동)의 작업 명세를 쓸 때 불러왔고, #4 워커에게 이 스킬의 Java SDK 문서를 읽게 했다 |
| Orca orchestration 안내 (`orca skills get orchestration`) | Orca 내장 | 사용한 Orca 설치본 | 없음 | 워커 병렬 실행, 작업 배정, 질문, 완료 보고 |

자동 리뷰 워크플로(PR #79)는 스킬이 아니다. 팀 프로젝트 저장소 codes-gy/beadv8_8_BBCC_BE(prgrms-be-adv-devcourse/beadv8_8_BBCC_BE의 포크)의 `.github/workflows/claude-review.yml`, `claude.yml`을 바탕으로, 리뷰 기준을 이 저장소의 AGENTS.md, 기획서, 아키텍처, ADR로 바꾸고 점검 항목(원장과 상태 전이, LlmGateway 단일 입구, Clock 주입, REQ-ID 테스트, 마이그레이션, API 계약)을 새로 썼으며, 리뷰 댓글에도 문구 규칙을 적용하고 대상 브랜치를 main으로, `fault-injection` 라벨 PR은 제외, 허용 도구에 `gh issue view`를 더했다(PR #79 본문).

---

## 5. 개발 과정 및 검증 결과

### 5.1 백엔드와 프론트엔드의 개발 과정

2026-12-04에 기획 문서와 뼈대(PR #2)부터 시작해 같은 날 P0부터 P2까지 병렬로 구현했다. 2026-12-08 기준 main 커밋 51개, 병합된 PR 50개, Issue 37개(열림 2개: #11 배포, #24 이 문서). 12월 6일부터 8일까지는 실제 Claude로 점검하며 찾은 결함을 고치고(PR #88, #90, #91) 사용자 요청으로 기능과 디자인을 더했다(PR #85 운영자 이용권 부여, PR #93 이력서 PDF 원본 보기와 공고 주소 등록과 화면 디자인, PR #94 SEED 디자인 시스템과 알림과 면접 결과 화면).

| 구분 | 에이전트 활용 | 관련 Issue와 PR |
|------|---------------|-----------------|
| 공통 기반 | 코디네이터가 기획서, ADR을 쓰고 뼈대를 만든 뒤, 게이트웨이와 인증을 먼저 병합하고 나머지 모듈을 병렬로 시작 | #1 (PR #2), #4 (PR #28), #3 (PR #30), ADR (PR #29) |
| 백엔드 | 모듈 하나를 워커 하나가 맡았다. 모듈 간 호출은 `application` 서비스와 포트로만 하고 ArchUnit이 강제한다. 다른 모듈의 결함을 발견하면 고치지 않고 `[결함]` Issue로 보고했다 | #5 (PR #36), #6 (PR #37), #7 (PR #32), #8 (PR #34), #9 (PR #47), #10 (PR #51), #13 (PR #52), #14 (PR #57), #15 (PR #56), #17 (PR #66), #18 (PR #68), #20 (PR #70), #53 (PR #55) |
| 프론트엔드 | 같은 Issue의 워커가 백엔드와 화면을 함께 만들었다. API 타입은 OpenAPI에서 생성해 손으로 고치지 않는다. Next.js 16.5 문서를 먼저 읽게 했다(frontend/AGENTS.md) | #39 (PR #43), #16 (PR #71), #21 (PR #75), 각 모듈 PR의 화면 |
| 테스트와 CI | E2E 시나리오 점검, 변이와 부하, 대응표, 문구 검사, 결함 주입 | #12 (PR #54), #23 (PR #49), #50 (PR #63), #22 (PR #62, #58~#61), #64 (PR #65), PR #33, #40 |
| 배포 준비 | 워크플로, 스모크 테스트, 사람이 할 일 문서 | #11 준비 (PR #48) |

### 5.2 테스트 실패와 수정 사례

[개발 기록](05-dev-log.md)에 34개 사례가 있다. 대표 사례:

| 사례 | 분류 | 무엇이 실패했나 | 원인과 수정 | Issue, PR |
|------|------|-----------------|-------------|-----------|
| 1 | 실제 결함 | 통합 테스트 5개가 컨텍스트를 띄우지 못함 | springdoc가 Spring Boot 4.2.0 모듈을 끌어와 4.1.3과 섞임. 버전을 하나로 맞춤 | #1, PR #2 |
| 4 | 실제 결함 | 백엔드 변경이 없는 PR에서 contract 검사가 실패 | 캐시에서 복원된 통합 테스트가 OpenAPI 문서를 복원하지 않음. 산출물 선언 | #26, PR #27 |
| 7 | 실제 결함 | 공고 통합 테스트 20여 개가 `PENDING`에 머묾 | 커밋 후 콜백 스레드에서 작업이 끝난 트랜잭션에 참여. 운영 스레드 풀의 `CallerRunsPolicy`도 같은 결함이라 함께 고침 | #8, PR #34 |
| 9 | 실제 결함 | 공격 문장을 정상 문장 사이에 끼우면 탐지 실패 4건 | 줄바꿈을 지운 텍스트에서 다음 줄 글자가 붙음. 줄 단위 형태를 따로 둠 | #6, PR #37 |
| 10 | 자동화 결함 | 병합 스크립트가 이전 커밋 결과를 통과로 읽음 | head 커밋의 check run만 확인, `--match-head-commit`. 브랜치 보호 규칙이 먼저 막음 | PR #34, #36 |
| 12 | 불안정한 테스트 | SSE 화면 테스트가 반복 실행 시 가끔 실패 | 화면 문구로 구독 완료를 가정. 구독 자체를 기다리게 고치고 36회 반복 통과 | #38, PR #41 |
| 13 | 실제 결함 | 공백만 다른 질문이 중복 검사를 통과 | 내부 연속 공백을 정규화 | #35, PR #42 |
| 14 | 환경 결함 | 병렬 워커의 E2E가 서로의 DB를 지움 | 작업 폴더별 compose 프로젝트와 포트 | #45, PR #46 |
| 23 | 실제 결함 | 면접 기록을 지우면 하루 시작 상한(10회) 우회 | 재현 테스트 6개 중 5개 실패 확인 후 시작 기록을 따로 남김 | #67, PR #69 |
| 25 | 실제 결함 | 실제 Claude 응답에 가운뎃점이 들어가 화면 문구 규칙을 어김 | 가짜 LLM에 없던 모델의 버릇. 프롬프트 규칙과 저장 전 정리 단계, 가짜 시나리오로 회귀 테스트 | #87, PR #88 |
| 26 | 실제 결함 | 실제 Claude 질문 생성이 없는 역량을 참조해 실패 | 쉼표가 든 역량 이름을 목록에서 둘로 읽음. 목록 매개변수를 JSON 배열로 | PR #90 |
| 29 | 실제 결함 | 서버가 Next.js로 띄운 공고 페이지를 읽지 못함 | Java HTTP 클라이언트의 h2c 업그레이드 요청을 Next.js가 처리하지 못함. HTTP/1.1로 고정 | PR #93 |
| 32 | 실제 결함 | SEED 버튼이 일부 화면에서 글자만 보임 | 테스트는 통과했지만 캡처에서 발견. CSS 층 순서 문제로 Tailwind 초기화가 버튼 모양을 지움 | PR #94 |
| 34 | CI 탐지 | 새 PR의 frontend 검사가 문구 규칙 위반 3건으로 실패 | 알림 문구 테스트가 금지 문자 목록을 글자 그대로 적음. 유니코드 이스케이프로 바꾸고 재검증 | PR #94 |

### 5.3 결함 주입 실험 (FI-1~FI-6)

테스트 전략 6장의 결함을 일부러 넣은 PR을 main 기준으로 만들고 CI가 실패해 병합이 막히는지 확인했다. 결함 주입 PR은 병합하지 않고 닫았다. 자세한 관찰은 [개발 기록](05-dev-log.md#결함-주입-실험-결과-issue-22).

| FI | 넣은 결함 | PR | CI 실행 | 실패한 검사 | 잡은 테스트 | 병합 차단 |
|----|-----------|----|---------|-------------|-------------|-----------|
| FI-1 | 지갑 행 잠금 제거 | [#58](https://github.com/codes-gy/ai-mock-interview/pull/58) | [47315624445](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315624445) | backend (통합 1 / 244) | REQ-CRD-03 동시 시작 2건 (기대 1, 실제 2) | BLOCKED |
| FI-2 | 꼬리 질문 상한 `<`를 `<=`로 | [#59](https://github.com/codes-gy/ai-mock-interview/pull/59) | [47315675710](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315675710) | backend (단위 3 / 657), e2e | REQ-ITV-03 3회째 꼬리 질문 | BLOCKED |
| FI-3 | 채점 파서가 `"4점"`을 4로 받음 | [#60](https://github.com/codes-gy/ai-mock-interview/pull/60) | [47315749301](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315749301) | backend (단위 4 / 657) | REQ-LLM-03 문자열 점수 거부 | BLOCKED |
| FI-4 | LLM 입력 필터의 마스킹 호출 누락 | [#61](https://github.com/codes-gy/ai-mock-interview/pull/61) | [47315821055](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315821055) | backend (단위 1 / 657) | REQ-PII-01 데이터 영역 마스킹 | BLOCKED |
| FI-5 | 파기 기준 `>`를 `>=`로 (하루 일찍 파기) | [#76](https://github.com/codes-gy/ai-mock-interview/pull/76) | [47349557728](https://github.com/codes-gy/ai-mock-interview/actions/runs/47349557728) | backend (단위 2 / 725, 통합 1 / 326) | REQ-RET-01 29일 정각은 아직 보관, 29일 23시 59분 59초에는 원본이 남음 | BLOCKED (뒤에 main이 바뀌어 BEHIND) |
| FI-6 | 공유 링크 열람에서 만료 검사 제거 | [#77](https://github.com/codes-gy/ai-mock-interview/pull/77) | [47349601197](https://github.com/codes-gy/ai-mock-interview/actions/runs/47349601197) | backend (통합 1 / 326) | REQ-SHR-03 만료 시각 정각부터 410 (기대 410, 실제 200) | 필수 검사 실패 (CI 종료 때 이미 BEHIND) |

여섯 결함 모두 의도한 테스트에서만 실패했고 필수 검사 backend가 실패해 병합할 수 없었다. FI-5부터는 CI 보강(#64) 뒤라 단위 테스트가 실패해도 통합 테스트까지 돌아 한 번에 보였다. FI-6은 순수 함수 테스트가 아니라 API 경계 테스트가 잡았다(규칙은 그대로이고 서비스가 규칙을 부르지 않는 결함). FI-1에서는 면접 시작의 부분 유일 인덱스가 먼저 막아 면접 API 동시성 테스트는 통과했고, 이용권 모듈 자체의 동시성 테스트가 잡았다(방어가 두 겹).

### 5.4 같은 하네스를 다른 작은 작업에 재사용한 사례

모듈 구현용으로 만든 환경(AGENTS.md, Issue와 PR 양식, `verify.sh`, 테스트 먼저, 워커 배정과 보고)을 작업 중 생긴 작은 일에 그대로 썼다. 모두 별도 Issue, 별도 worktree, 같은 완료 조건으로 처리했다.

| 작업 | 종류 | Issue, PR |
|------|------|-----------|
| 리프레시 토큰 동시 갱신 10초 유예 | 기능 보완 (사용자 결정 반영) | #31, PR #44 |
| 공백만 다른 질문 중복 통과 | 다른 모듈 워커가 발견한 결함 | #35, PR #42 |
| 공고 상세 SSE 테스트 불안정 | 불안정한 테스트 | #38, PR #41 |
| 병렬 E2E 충돌 | 개발 환경 결함 | #45, PR #46 |
| 살아남은 변이 13개 보강 | 테스트 고도화 | #50, PR #63 |
| 평가 없이 남은 면접 복구 | 운영 결함 | #53, PR #55 |
| 문구 검사를 백엔드 결과와 분리 | CI 개선 (결함 주입에서 발견) | #64, PR #65 |
| 하루 상한 우회 | 실제 결함 | #67, PR #69 |
| 삭제와 탈퇴 시 면접 스트림 끊기 | 기능 보완 | #72, PR #74 |
| 운영자의 이용권 부여와 회수 | 사용자 요청 기능 | #83, PR #85 |
| 이용권 내역을 최신순으로, 대시보드의 최근 면접을 결과 화면으로 옮김 | 사용자 요청 화면 수정 | PR #93, #94 |

같은 저장소에서 만든 보조 도구: 기획서에서 Issue를 만드는 스크립트(`scripts/issues/create_from_spec.py`, PR #25), Markdown 문서를 PDF로 만드는 스크립트(`scripts/docs/md2pdf.py`, 사례 11에서 실패를 성공으로 보이던 결함 수정), 문구 검사(`scripts/text/plain_text.py`, PR #33, #40), 대응표 생성(`scripts/traceability.py`, PR #49).

### 5.5 CI 검증 결과

| 항목 | 결과 |
|------|------|
| 최신 main CI | [48046510878](https://github.com/codes-gy/ai-mock-interview/actions/runs/48046510878) (`2245497`): backend, frontend, contract, e2e 모두 success |
| 직전 main CI 2회 | [48023900021](https://github.com/codes-gy/ai-mock-interview/actions/runs/48023900021) (`f05b0fd`), [47635412632](https://github.com/codes-gy/ai-mock-interview/actions/runs/47635412632) (`9cd6409`) 모두 success |
| 병합된 PR 50개 | 브랜치 보호 규칙상 모두 필수 검사 4개 통과 후 병합 |
| 결함 주입 PR | 6개 모두 필수 검사 실패, 병합 불가 (5.3절) |
| 배포 워크플로 | [48047251034](https://github.com/codes-gy/ai-mock-interview/actions/runs/48047251034) (`2245497`) 성공 종료했지만 비밀 값이 아직 없어 "배포 건너뜀: 설정 필요" 단계로 끝남. 실제 배포는 하지 않았다 |

---

## 6. 사람이 내린 결정 목록

에이전트가 혼자 정하지 않고 사람(사용자)이 고른 것이다. 근거는 ADR, Issue와 PR 본문, Issue #24 코멘트다.

| 결정 | 내용 | 근거 |
|------|------|------|
| 주제와 범위 | AI 모의면접, 16개 모듈(P0 7, P1 5, P2 4)과 범위 축소 순서 | 기획서 5장 |
| 기술 스택 | Kotlin + Spring Boot, Next.js, PostgreSQL, 모듈형 모놀리스 | 기획서 15장, ADR-001, ADR-002 |
| 배포처 | Vercel(프론트) + Heroku(백엔드, Postgres) | ADR-010 |
| LLM 공급자 | Claude API, 모델 `claude-opus-5-5`. 개발, CI, E2E, 데모는 가짜 LLM | 기획서 16장, ADR-005 |
| 데모 계정 | 공용 계정 하나, 막히면 가입해서 사용 | Issue #24 코멘트 |
| 인증 | 같은 출처 프록시와 HttpOnly 쿠키, 액세스 15분과 리프레시 14일, 교체 후 10초 재사용 유예 | ADR-003, #31 (PR #44) |
| LLM 작업 방식 | 비동기 실행과 SSE 알림(Heroku 30초 제한 대응) | ADR-012 ("사용자가 비동기 + SSE를 선택") |
| 실시간 응답 방식 | 방식 B: 검사를 통과해 저장된 텍스트를 조각으로 전송. 실제 대기 시간은 줄지 않음 | ADR-013, #16 (PR #71) |
| 하루 시작 상한 | 10회, 시스템 실패(FAILED)는 세지 않고 포기와 만료는 셈, 한국 시간 자정 기준. 기록을 지워도 줄지 않음 | PR #47, #67 (PR #69) |
| 공고 삭제 | 면접에 쓴 공고는 목록에서만 숨기고 면접 화면에서는 보임 | PR #47 |
| 공고 분석 비용 | 이용권을 차감하지 않고 상한도 두지 않음 | Issue #24 코멘트 |
| 이력서 | 경험을 찾지 못한 이력서도 완료로 두고 공고 기반 질문으로 진행 | PR #57 |
| 보관과 파기 | 이력서 원본을 별도 표로 분리해 30일 뒤 파기 | #17 (PR #66) |
| 탈퇴 | 탈퇴와 삭제 시 SSE와 면접 스트림 연결을 끊음, 원장 멱등 키의 사용자 번호는 그대로 둠 | #67, #72 |
| 공유 링크 | 토큰은 해시만 저장(만든 직후 한 번만 복사), 공고 본문 미포함, 개수 상한 없음 | Issue #24 코멘트, PR #68 |
| 성장 추적 | 이력서 배분을 먼저 채우고 남은 자리에 약한 역량 | PR #70 |
| 음성 | Google 전송은 화면과 README 개인정보 안내에 적음, 읽어 주기 기본 꺼짐 | Issue #24 코멘트, PR #75 |
| 문구 규칙 | 가운뎃점, 긴 대시, 화살표, 이모지, AI 서명 금지. CI가 강제 | AGENTS.md, PR #33, #40 |
| 대응표 | CI에서 강제하지 않고 제출 전에 다시 생성 (병렬 PR 충돌) | Issue #24 코멘트 |

---

## 7. 공모전 체크리스트 대응표

| # | 항목 | 근거 | 상태 |
|---|------|------|------|
| 1 | [서비스 기획 및 배포] 문제, 사용자, 핵심 기능과 완료 조건, 서비스 주소 | 1장, [기획서](01-spec.md) 1~7장(요구사항 85개와 완료 조건), [배포 안내](07-deploy.md), README 맨 위 표 | 기획 완료, 서비스 주소는 배포 후 추가 |
| 2 | [핵심 기능 구현] 고유 비즈니스 로직, 프론트, 백엔드, 저장소 연동 | 1.2절, [아키텍처](02-architecture.md), 모듈 PR(5.1절), Flyway 마이그레이션, 대응표(3.3절) | 충족 |
| 3 | [사용자 흐름 및 안정성] 주요 흐름과 입력 오류, 예외 처리 | 1.3절 E2E S1~S6, Problem Details 오류 코드(아키텍처 3.5절), LLM 실패 재시도와 환불(S2), 프론트의 오류 상태 테스트 | 충족 |
| 4 | [GitHub 작업 관리] Issue와 PR로 요구사항, 구현, 리뷰 결과 관리 | Issue 37개, PR 57개(병합 50, 결함 주입 6, 열림 1), PR 템플릿, 결정과 리뷰 반영을 PR 본문에 기록(예: PR #57 "결정 반영 (리뷰 후)"), 자동 리뷰 워크플로 [PR #79](https://github.com/codes-gy/ai-mock-interview/pull/79), 리뷰 실행 기록: Secret 등록 후 추가 | 충족. 지금까지의 리뷰는 코디네이터 에이전트의 검토와 PR 본문 기록이다. PR 댓글로 남는 자동 리뷰는 PR #79 병합 후부터 |
| 5 | [에이전트 개발 환경] 작업 지침, 실행 환경, 도구, 테스트 명령 | 4.1~4.2절, AGENTS.md 명령표, `scripts/verify.sh`, `scripts/e2e.sh`(작업 폴더 격리) | 충족 |
| 6 | [반복 검증 및 개선] 실패 확인, 분석, 수정, 재검증, 완료와 인계 조건, 결함 탐지 사례 | 4.4절, [에이전트 작업 방식](04-agent-workflow.md) 4~6장, 5.2절(사례 34개 중 대표 14개) | 충족 |
| 7 | [백엔드 테스트] 단위, API와 저장소 통합, 정상, 실패, 경계 | 3.2절(단위 735, 통합 334), 테스트 이름의 REQ-ID와 [정상] [실패] [경계] 대응(대응표) | 충족 |
| 8 | [프론트엔드 테스트] 사용자 행동, 입력 검증, 화면 상태, API 연동 | 3.2절(253개, MSW로 오류 응답 재현, 가짜 EventSource와 가짜 음성 엔진) | 충족 |
| 9 | [E2E 테스트] 실제 브라우저에서 핵심 흐름 | 1.3절(S1~S6), 3.2절(실제 Next.js + Spring + PostgreSQL) | 충족 |
| 10 | [CI 자동화 및 테스트 품질] 자동 실행, 실패 시 병합 차단, 독립 데이터, 의미 있는 검증 | 3.7절(필수 검사 4개, 브랜치 보호), 2.5절(테스트마다 새 데이터), 5.3절(결함 주입 PR 6개 모두 필수 검사 실패로 병합 불가) | 충족 |
| 11 | [문서화] 서비스 주소, 실행과 테스트 방법, 테스트 계정, 대응표, 커버리지, 미검증 영역, 에이전트 활용, CI 결과 | [README](../README.md), 이 문서 1~5장 | 서비스 주소만 배포 후 추가 |
| 12 | [서비스 구동 영상] | README 맨 위 표 | 미완료 (녹화는 사람이 한다) |
| 13 | [개발 과정 자동화] (선택) | 4.5절. 자동 코드 리뷰 [PR #79](https://github.com/codes-gy/ai-mock-interview/pull/79)(PR 이벤트로 Claude가 리뷰, 초안과 결함 주입 PR 제외, 새 push 시 이전 리뷰 취소, 재시도 없음, 20분 제한, 실행 기록: Secret 등록 후 추가), CI와 병합 차단, main 병합 후 배포 워크플로, 수동 변이 워크플로, 병합 스크립트의 커밋 고정과 CI 직접 실행, 작업 폴더별 E2E 격리, 문구 검사, Issue 생성과 대응표 생성 스크립트 | 일부. 이벤트 기반 자동 리뷰는 PR #79(Secret 등록 후 병합), 이벤트 기반 자동 수정은 구현하지 않았다 |
| 14 | [테스트 고도화] (선택) | 3.5절(변이 테스트, 부하 테스트), 5.3절(결함 주입), 속성 기반 테스트(이용권 원장 불변식, 마스킹), 동시성 통합 테스트, ArchUnit, OpenAPI 계약 검사 | 충족 |
| 15 | [서비스 완성도] (선택) | P1, P2 모듈(이력서, 답변 지표, 실시간, 파기, 공유, 운영 대시보드, 성장, 음성), 사용자 요청으로 더한 운영자의 이용권 부여와 회수(Issue #83, 동시성과 멱등 키 검증 포함), 공고 주소로 등록(서버가 페이지를 읽고 내부망 주소 차단, ADR-017), 당근 SEED 디자인 시스템(ADR-018), 알림(종과 잠깐 뜨는 알림, REQ-NTF-01~03), 면접 결과 모아 보기(REQ-GRW-03), ADR 18개, 개인정보 안내(1.6절), 이 문서 | 충족 |
