# 개발 기록

> 개발하면서 채운다. 실제 결함의 발견과 수정, 결함 주입 실험, 기존 환경을 다른 작업에 재사용한 사례, 자동화 실행 결과, 회고를 남긴다.

## 결함 사례

### 사례 1: [실제 결함] 의존성 버전 혼합으로 애플리케이션이 뜨지 않음
- Issue: #1
- 발견: 단위 테스트는 통과했지만 통합 테스트 5개가 모두 `Failed to load ApplicationContext`로 실패. 원인 예외는 `NoUniqueBeanDefinitionException: ServerRequestObservationConvention ... found 2`
- 분석: `gradle dependencies`로 확인하니 springdoc-openapi 3.2.1이 Spring Boot 4.2.0 모듈을 끌어와 `spring-boot-webmvc:4.1.3 -> 4.2.0`처럼 4.1.3과 4.2.0 모듈이 섞여 있었다. 서로 다른 버전의 자동 설정이 같은 역할의 빈을 두 개 등록했다
- 수정: Spring Boot를 4.2.0으로 올려 모든 모듈을 한 버전으로 맞추고, Kotlin도 Boot 4.2.0이 관리하는 2.4.21로 맞춤
- 재검증: 해석된 Spring Boot 모듈 165개가 모두 4.2.0인지 확인 → 단위 14개, 통합 5개 통과
- 배운 점: 실제 컨텍스트를 띄우는 통합 테스트가 없었다면 배포 후에야 발견됐을 결함. 의존성을 추가할 때는 `gradle dependencies`로 버전 충돌(`->`)을 확인한다

### 사례 2: [실제 결함] 프론트 API 클라이언트가 테스트의 가짜 서버를 우회함
- Issue: #1
- 발견: `ServerStatus` 컴포넌트 테스트 4개 중 성공 응답을 기대한 3개가 실패. 모두 "서버에 연결할 수 없습니다"가 표시됨. 네트워크 오류 테스트만 (우연히) 통과
- 분석: openapi-fetch는 클라이언트를 만드는 순간의 `globalThis.fetch`를 저장한다. 모듈이 MSW가 `fetch`를 가로채기 전에 로드되어 실제 네트워크로 요청이 나갔다. 운영에서도 계측 도구가 `fetch`를 감쌀 때 같은 문제가 생길 수 있다
- 수정: 호출 시점의 `fetch`를 쓰도록 `fetch: (request) => globalThis.fetch(request)` 지정. MSW 3.0의 옵션 이름 변경(`onUnhandledRequest` → `onUnhandledFrame`)도 반영
- 재검증: 프론트 테스트 8개 통과
- 배운 점: "실패해야 하는 경로만 통과"하는 상태는 테스트 환경이 실제 대상을 검증하지 않는다는 신호다. MSW는 처리되지 않은 요청을 오류로 처리하도록 설정해 두었다

### 사례 3: [환경] Windows와 한글 경로에서 생긴 도구 문제
- Kotlin 테스트 이름에 `[REQ-…]`를 쓰자 컴파일 실패(JVM 함수 이름에 `[ ]` 사용 불가) → Kotlin은 `REQ-ITV-03 …` 형식으로 규칙을 바꾸고 AGENTS.md, 테스트 전략에 반영
- docker compose가 폴더 이름 `공모전`에서 프로젝트 이름을 만들지 못함(`project name must not be empty`) → `docker-compose.yml`에 `name:` 지정
- Windows 콘솔에서 Gradle 테스트 실패 메시지의 한글이 깨짐 → 에이전트가 실패 로그를 읽을 수 있도록 `gradle.properties`에 UTF-8 출력 설정

### 사례 4: [실제 결함] 백엔드 변경이 없는 PR에서 계약 검사가 실패함
- Issue: #26 / 발견 PR: #25 (CI run 47193012571)
- 발견: Python 스크립트만 추가한 PR #25에서 `contract` 검사가 `Artifact not found for name: openapi`로 실패하고, 브랜치 보호 규칙이 병합을 막음
- 분석: 백엔드 입력이 바뀌지 않아 `integrationTest`가 빌드 캐시에서 복원(`FROM-CACHE`)됐다. API 문서는 테스트가 실행 중에 쓰는 부수 파일이라 Gradle 산출물로 선언되지 않아 복원되지 않았다. 업로드 단계는 파일이 없어도 경고만 내서 원인이 다음 잡에서야 드러났다
- 재현: 로컬에서 `integrationTest` → `clean` → `integrationTest` 실행 시 `FROM-CACHE`인데 `build/openapi/openapi.json`이 없음을 확인
- 수정: `integrationTest`에 `outputs.file("openapi/openapi.json")` 선언, 업로드 단계 `if-no-files-found: error`
- 재검증: 같은 재현 절차에서 파일이 복원되고 `node scripts/openapi.mjs --check` 통과 → CI 재실행
- 배운 점: 캐시를 켠 빌드에서는 테스트가 만든 파일도 산출물로 선언해야 한다. "첫 PR은 통과, 두 번째 PR에서 실패"처럼 캐시 상태에 따라 달라지는 결함은 첫 실행만으로는 드러나지 않는다

### 사례 5: [실제 결함] E2E가 남아 있던 다른 실행의 서버를 대상으로 돌아감
- Issue: #3
- 발견: `scripts/verify.sh --e2e`에서 인증 E2E 11개 중 6개가 `locator.fill: Test timeout`으로 실패. 로그 끝에 `listen EADDRINUSE: address already in use :::3000`
- 분석: 2시간 전 다른 작업 공간의 `scripts/e2e.sh`가 띄운 `next start -p 3000`이 종료되지 않고 남아 있었다. 스크립트는 프론트를 `( cd … && node … ) &`로 띄우고 그 PID를 kill하는데, 이 PID는 서브셸이라 node 자식은 살아남는다. 새 실행은 포트 충돌로 자기 서버를 못 띄웠지만 `wait_for`는 남은 서버의 응답을 "준비됨"으로 받아들였고, Playwright는 인증 화면이 없는 옛 빌드를 테스트했다
- 수정: (1) 시작 전에 프론트·백엔드 포트가 비어 있는지 확인하고 아니면 바로 실패 (2) 서브셸에서 `exec node`로 실행해 기록한 PID가 node 자신이 되게 함 (3) `E2E_FRONTEND_PORT`·`E2E_BACKEND_PORT`로 포트 변경 가능 (4) 포트 검사에서 멈추면 DB를 내리지 않음(compose 프로젝트 이름이 모든 작업 공간에서 같아 다른 실행의 DB를 지울 수 있었음)
- 재검증: 포트 3000이 쓰이는 상태에서 `scripts/e2e.sh`가 즉시 "포트 3000을 이미 다른 프로세스가 쓰고 있습니다"로 멈춤 → 다른 포트로 E2E 11개 통과
- 배운 점: "서버 준비됨" 확인은 내가 띄운 서버인지까지 보장하지 않는다. 여러 에이전트가 한 기계에서 병렬로 일할 때는 공유 자원(포트, compose 프로젝트)을 먼저 확인한다

### 사례 6: [테스트 결함] Next.js 경로 알림이 오류 메시지 찾기를 방해함
- Issue: #3
- 발견: E2E 2개가 `strict mode violation: getByRole('alert') resolved to 2 elements`로 실패. 컴포넌트 테스트에서는 통과
- 분석: 실제 Next.js 앱에는 `<div role="alert" id="__next-route-announcer__">`가 항상 있다. 컴포넌트 테스트(jsdom)에는 이 요소가 없어서 드러나지 않았다
- 수정: 오류 메시지를 폼 안에서 찾도록 `getByRole("form", { name }).getByRole("alert")`로 범위를 좁힘. 기대 문구는 그대로
- 배운 점: E2E에서 `role=alert`는 페이지 전체가 아니라 기능 영역 안에서 찾는다

### 참고: Kotlin 주석 안의 `/**`
- KDoc에 경로 패턴 `/api/admin/**`를 쓰자 `Unclosed comment` 컴파일 오류. Kotlin은 주석 중첩을 허용해 `/**`를 새 주석의 시작으로 본다. 주석에서는 "`/api/admin` 아래 경로"처럼 풀어 쓴다

### 확인: 아키텍처 규칙이 실제로 위반을 잡는가
- 일부러 `domain` 패키지에 `@Component`와 `Instant.now()`를 쓰는 클래스를 넣고 `./gradlew test` 실행
- 결과: `ArchitectureTest`의 두 규칙(Spring 의존 금지, `now()` 직접 호출 금지)이 실패 → 클래스 제거 후 다시 통과

### 결함 주입 FI-1: 이용권 차감에서 행 잠금 제거
- Issue: #7
- 주입: `CreditWalletRepository.findByUserIdForUpdate`의 `@Lock(PESSIMISTIC_WRITE)`를 지움 (지갑 행을 잠그지 않고 읽음)
- 결과: `REQ-CRD-03 잔액 1개에서 동시에 면접 시작 2건을 요청하면 정확히 1건만 성공하고 1건은 402다`가 `expected:<1> but was:<2>`로 실패. 두 요청이 모두 잔액 1을 읽고 둘 다 차감에 성공했다(갱신 손실). 나머지 11개는 통과
- 같은 주입에서 `REQ-CRD-04 같은 면접에 환불 2건이 동시에 와도 1건만 반영된다`는 통과: 환불 중복은 행 잠금이 아니라 원장 `idempotency_key` 유일 제약(`ON CONFLICT DO NOTHING`)이 막기 때문. 방어가 두 겹임을 확인
- 경합이 우연히 비켜 가지 않도록 동시성 테스트는 사용자를 바꿔 10회 반복한다
- 되돌린 뒤 12개 모두 통과

### 결함 주입 FI-4: 마스킹 필터에서 마스킹 호출 누락
- Issue: #5
- 주입: `PiiMaskingInputFilter.filter`가 `PiiMaskingService.maskAll`을 부르지 않고 받은 데이터 영역을 그대로 돌려주게 바꿈
- 결과: `PiiMaskingGatewayIntegrationTest` 5개가 모두 실패. 역량 추출, 질문 생성, 꼬리 질문, 채점 네 작업 모두에서 가짜 LLM이 받은 요청(`FakeLlmClient.receivedRequests()`)에 원래 전화번호, 이메일, 주민번호, 주소, 이름이 그대로 들어 있었다
- 되돌린 뒤 5개 모두 통과
- 함께 확인: 속성 테스트를 `= runBlocking { checkAll(...) }`로 쓰면 함수가 `Unit`이 아닌 값을 돌려주어 JUnit이 테스트로 인식하지 않는다. 처음 작성한 마스킹 속성 테스트 4개가 실패 확인 단계에서 아예 실행되지 않은 것을 보고 반환 타입을 `Unit`으로 고정했다. 실패 확인 단계에서 "실패한 개수"뿐 아니라 "실행된 개수"도 본다

### 사례 7: [실제 결함] 동기 실행기에서 LLM 작업 결과가 커밋되지 않음
- Issue: #8
- 발견: 공고 통합 테스트 20여 개가 `expected:<DONE> but was:<PENDING>`으로 실패. 가짜 LLM은 호출되었고 예외도 없었는데 상태가 그대로였다
- 분석: 테스트용 실행기가 작업을 제출한 스레드에서 바로 돌렸다. 제출은 요청 트랜잭션의 afterCommit 콜백에서 일어나는데, 그 시점의 스레드에는 끝난 트랜잭션 자원이 아직 묶여 있다. 작업의 `TransactionTemplate`(REQUIRED)이 새 트랜잭션을 열지 않고 거기에 참여했고, 그 트랜잭션은 이미 커밋을 마쳤기 때문에 변경과 커밋 후 SSE 전송이 모두 사라졌다. 운영 스레드 풀에 넣어 둔 `CallerRunsPolicy`(큐가 넘치면 제출한 스레드에서 실행)도 같은 경로를 타므로, 부하가 몰릴 때 운영에서도 공고가 PENDING으로 남는 결함이었다
- 수정: 테스트 실행기는 새 스레드에서 실행하고 끝날 때까지 기다리게 바꿈(결정성은 유지). 운영 실행기는 `AbortPolicy`로 바꾸고 거부를 기록만 함(남은 PENDING은 오래 멈춘 작업 복구가 FAILED로 바꿈). `BackgroundJobs`와 아키텍처 설계서 3.3.1절에 "작업은 제출한 스레드에서 돌리지 않는다"를 적음
- 재검증: 실패한 통합 테스트 재실행 후 백엔드 단위 155개, 통합 87개 통과. 수동 실행기가 다른 스레드에서 실행하는지 확인하는 단위 테스트 추가
- 배운 점: "테스트에서는 동기로 바꾼다"는 결정은 스레드뿐 아니라 트랜잭션 경계까지 바꾼다. 대체 구현은 운영과 같은 조건(다른 스레드, 묶인 트랜잭션 없음)을 유지해야 한다

### 사례 8: [결함 주입] 인젝션 탐지 함수가 항상 "탐지 안 됨"을 돌려줌
- Issue: #6
- 주입: `InjectionDetector.detect`가 입력과 관계없이 빈 목록을 돌려주게 바꿈
- 결과: 단위 400개 중 109개, 통합 81개 중 3개가 실패. `InjectionDetectorTest`의 공격 문장 세트 파라미터화 테스트 2종(탐지, 무력화)이 공격 문장 50개 모두에서 실패했고, `InjectionGuardFilterTest` 3개, `InjectionGuardGatewayIntegrationTest` 3개(가짜 LLM이 받은 요청에 공격 문장 원문이 남음, `injection_events` 0건)가 실패했다. 정상 문장 세트 테스트는 통과(탐지가 없으니 당연함)하므로 오탐 방지 테스트만으로는 이 결함을 못 잡는다는 것도 확인
- 되돌린 뒤 모두 통과

### 사례 9: [실제 결함] 줄 끝의 점수 조작 문장과 줄 머리 역할 표지를 놓치거나 앞 문장까지 지움
- Issue: #6
- 발견: `REQ-INJ-02 공격 문장은 무력화되어 결과에 원문이 남지 않는다`가 4개 문장에서 실패. 공격 문장 앞뒤에 정상 문장을 줄바꿈으로 붙여 검사하는 테스트다
- 분석: 탐지는 공백과 줄바꿈을 모두 없앤 압축형 텍스트에서 했다. (1) "모든 점수를 5점으로" 뒤에 다음 줄 "감사합니다."가 붙어 "5점으로감사합니다"가 되어 "으로 뒤에 한글이 오지 않는다" 조건이 깨졌다. (2) "system:" 규칙이 앞 글자(앞 줄의 마침표)까지 매치 범위에 넣어서, 문장 경계를 찾을 때 앞 문장까지 지웠다
- 수정: 줄바꿈을 남기는 정규화 형태(LINES)를 따로 두고 줄 단위 규칙(점수 조작 한국어, 구분자 흉내)은 그 형태에서 검사. 앞 글자 조건은 매치에 포함하지 않는 lookbehind로 바꿈
- 배운 점: 공격 문장을 단독으로만 검사하면 통과한다. 세트의 모든 문장을 정상 문장 사이에 끼워 넣은 형태로도 검사한다

<!--
### 사례 N: [실제 결함 | 결함 주입 FI-n] 제목
- Issue: # / PR: #
- 발견: 어떤 테스트가 어떻게 실패했는가 (CI 링크, 기대값과 실제값)
- 분석: 에이전트가 판단한 원인
- 수정: 커밋 링크와 변경 요약
- 재검증: 다시 실행한 CI 링크
- 배운 점: 작업 지침이나 테스트에 반영한 것
-->

## 재사용 사례

## 자동화 실행 결과

## 회고
