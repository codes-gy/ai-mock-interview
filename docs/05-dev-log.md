# 개발 기록

> 개발하면서 채운다. 실제 결함의 발견과 수정, 결함 주입 실험, 기존 환경을 다른 작업에 재사용한 사례, 자동화 실행 결과, 회고를 남긴다.

## 결함 사례

### 사례 1: [실제 결함] 의존성 버전 혼합으로 애플리케이션이 뜨지 않음
- Issue: #1
- 발견: 단위 테스트는 통과했지만 통합 테스트 5개가 모두 `Failed to load ApplicationContext`로 실패. 원인 예외는 `NoUniqueBeanDefinitionException: ServerRequestObservationConvention ... found 2`
- 분석: `gradle dependencies`로 확인하니 springdoc-openapi 3.2.1이 Spring Boot 4.2.0 모듈을 끌어와 `spring-boot-webmvc:4.1.3 -> 4.2.0`처럼 4.1.3과 4.2.0 모듈이 섞여 있었다. 서로 다른 버전의 자동 설정이 같은 역할의 빈을 두 개 등록했다
- 수정: Spring Boot를 4.2.0으로 올려 모든 모듈을 한 버전으로 맞추고, Kotlin도 Boot 4.2.0이 관리하는 2.4.21로 맞춤
- 재검증: 해석된 Spring Boot 모듈 165개가 모두 4.2.0인지 확인했고, 단위 14개와 통합 5개 통과
- 배운 점: 실제 컨텍스트를 띄우는 통합 테스트가 없었다면 배포 후에야 발견됐을 결함. 의존성을 추가할 때는 `gradle dependencies`로 버전 충돌(`->`)을 확인한다

### 사례 2: [실제 결함] 프론트 API 클라이언트가 테스트의 가짜 서버를 우회함
- Issue: #1
- 발견: `ServerStatus` 컴포넌트 테스트 4개 중 성공 응답을 기대한 3개가 실패. 모두 "서버에 연결할 수 없습니다"가 표시됨. 네트워크 오류 테스트만 (우연히) 통과
- 분석: openapi-fetch는 클라이언트를 만드는 순간의 `globalThis.fetch`를 저장한다. 모듈이 MSW가 `fetch`를 가로채기 전에 로드되어 실제 네트워크로 요청이 나갔다. 운영에서도 계측 도구가 `fetch`를 감쌀 때 같은 문제가 생길 수 있다
- 수정: 호출 시점의 `fetch`를 쓰도록 `fetch: (request) => globalThis.fetch(request)` 지정. MSW 3.0의 옵션 이름 변경(`onUnhandledRequest`가 `onUnhandledFrame`으로 바뀜)도 반영
- 재검증: 프론트 테스트 8개 통과
- 배운 점: "실패해야 하는 경로만 통과"하는 상태는 테스트 환경이 실제 대상을 검증하지 않는다는 신호다. MSW는 처리되지 않은 요청을 오류로 처리하도록 설정해 두었다

### 사례 3: [환경] Windows와 한글 경로에서 생긴 도구 문제
- Kotlin 테스트 이름에 `[REQ-…]`를 쓰자 컴파일 실패(JVM 함수 이름에 `[ ]` 사용 불가). Kotlin은 `REQ-ITV-03 …` 형식으로 규칙을 바꾸고 AGENTS.md, 테스트 전략에 반영
- docker compose가 폴더 이름 `공모전`에서 프로젝트 이름을 만들지 못함(`project name must not be empty`), `docker-compose.yml`에 `name:` 지정
- Windows 콘솔에서 Gradle 테스트 실패 메시지의 한글이 깨짐, 에이전트가 실패 로그를 읽을 수 있도록 `gradle.properties`에 UTF-8 출력 설정

### 사례 4: [실제 결함] 백엔드 변경이 없는 PR에서 계약 검사가 실패함
- Issue: #26 / 발견 PR: #25 (CI run 47193012571)
- 발견: Python 스크립트만 추가한 PR #25에서 `contract` 검사가 `Artifact not found for name: openapi`로 실패하고, 브랜치 보호 규칙이 병합을 막음
- 분석: 백엔드 입력이 바뀌지 않아 `integrationTest`가 빌드 캐시에서 복원(`FROM-CACHE`)됐다. API 문서는 테스트가 실행 중에 쓰는 부수 파일이라 Gradle 산출물로 선언되지 않아 복원되지 않았다. 업로드 단계는 파일이 없어도 경고만 내서 원인이 다음 잡에서야 드러났다
- 재현: 로컬에서 `integrationTest`, `clean`, `integrationTest`를 차례로 실행하면 `FROM-CACHE`인데 `build/openapi/openapi.json`이 없음을 확인
- 수정: `integrationTest`에 `outputs.file("openapi/openapi.json")` 선언, 업로드 단계 `if-no-files-found: error`
- 재검증: 같은 재현 절차에서 파일이 복원되고 `node scripts/openapi.mjs --check` 통과를 확인한 뒤 CI 재실행
- 배운 점: 캐시를 켠 빌드에서는 테스트가 만든 파일도 산출물로 선언해야 한다. "첫 PR은 통과, 두 번째 PR에서 실패"처럼 캐시 상태에 따라 달라지는 결함은 첫 실행만으로는 드러나지 않는다

### 사례 5: [실제 결함] E2E가 남아 있던 다른 실행의 서버를 대상으로 돌아감
- Issue: #3
- 발견: `scripts/verify.sh --e2e`에서 인증 E2E 11개 중 6개가 `locator.fill: Test timeout`으로 실패. 로그 끝에 `listen EADDRINUSE: address already in use :::3000`
- 분석: 2시간 전 다른 작업 공간의 `scripts/e2e.sh`가 띄운 `next start -p 3000`이 종료되지 않고 남아 있었다. 스크립트는 프론트를 `( cd … && node … ) &`로 띄우고 그 PID를 kill하는데, 이 PID는 서브셸이라 node 자식은 살아남는다. 새 실행은 포트 충돌로 자기 서버를 못 띄웠지만 `wait_for`는 남은 서버의 응답을 "준비됨"으로 받아들였고, Playwright는 인증 화면이 없는 옛 빌드를 테스트했다
- 수정: (1) 시작 전에 프론트, 백엔드 포트가 비어 있는지 확인하고 아니면 바로 실패 (2) 서브셸에서 `exec node`로 실행해 기록한 PID가 node 자신이 되게 함 (3) `E2E_FRONTEND_PORT`, `E2E_BACKEND_PORT`로 포트 변경 가능 (4) 포트 검사에서 멈추면 DB를 내리지 않음(compose 프로젝트 이름이 모든 작업 공간에서 같아 다른 실행의 DB를 지울 수 있었음)
- 재검증: 포트 3000이 쓰이는 상태에서 `scripts/e2e.sh`가 즉시 "포트 3000을 이미 다른 프로세스가 쓰고 있습니다"로 멈춤, 다른 포트로 E2E 11개 통과
- 배운 점: "서버 준비됨" 확인은 내가 띄운 서버인지까지 보장하지 않는다. 여러 에이전트가 한 기계에서 병렬로 일할 때는 공유 자원(포트, compose 프로젝트)을 먼저 확인한다

### 사례 6: [테스트 결함] Next.js 경로 알림이 오류 메시지 찾기를 방해함
- Issue: #3
- 발견: E2E 2개가 `strict mode violation: getByRole('alert') resolved to 2 elements`로 실패. 컴포넌트 테스트에서는 통과
- 분석: 실제 Next.js 앱에는 `<div role="alert" id="__next-route-announcer__">`가 항상 있다. 컴포넌트 테스트(jsdom)에는 이 요소가 없어서 드러나지 않았다
- 수정: 오류 메시지를 폼 안에서 찾도록 `getByRole("form", { name }).getByRole("alert")`로 범위를 좁힘. 기대 문구는 그대로
- 배운 점: E2E에서 `role=alert`는 페이지 전체가 아니라 기능 영역 안에서 찾는다

### 참고: Kotlin 주석 안의 `/**`
- KDoc에 경로 패턴 `/api/admin/`를 쓰자 `Unclosed comment` 컴파일 오류. Kotlin은 주석 중첩을 허용해 `/`를 새 주석의 시작으로 본다. 주석에서는 "`/api/admin` 아래 경로"처럼 풀어 쓴다

### 확인: 아키텍처 규칙이 실제로 위반을 잡는가
- 일부러 `domain` 패키지에 `@Component`와 `Instant.now()`를 쓰는 클래스를 넣고 `./gradlew test` 실행
- 결과: `ArchitectureTest`의 두 규칙(Spring 의존 금지, `now()` 직접 호출 금지)이 실패했고, 클래스를 지운 뒤 다시 통과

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

### 사례 10: [자동화 결함] 병합 스크립트가 이전 커밋의 검사 결과를 통과로 판단함
- 관련 PR: #34, #36
- 발견: PR #34의 브랜치를 main에 맞춰 갱신한 직후 스크립트가 "검사 통과"로 판단하고 병합을 시도했지만, 브랜치 보호 규칙이 "필수 검사 4개가 아직 없다"며 병합을 거부했다
- 분석: 갱신 직후에는 GitHub이 PR의 검사 상태로 이전 커밋의 결과를 잠시 돌려준다. 스크립트가 커밋을 구분하지 않고 그 결과를 읽었다. 같은 날 GitHub의 PR 이벤트 지연(CI 시작이 수십 분 늦어짐)도 겹쳤다
- 수정: 갱신 후 head 커밋이 바뀌기를 기다리고, 그 커밋의 check run만 확인한다. 병합할 때 `--match-head-commit`으로 커밋을 고정해서 그 사이 커밋이 바뀌면 병합하지 않는다. PR 이벤트로 CI가 시작되지 않으면 workflow_dispatch로 같은 커밋을 직접 검사한다
- 배운 점: 자동화가 틀려도 브랜치 보호 규칙이 마지막에 막아 주었다. 자동화는 사람이 정한 안전장치를 우회하지 않는 방향으로 만든다

### 사례 11: [도구 결함] 문서 PDF가 갱신되지 않았는데 성공으로 보임
- 발견: 문구 정리 후 PDF를 다시 만들고 페이지를 이미지로 열어 보니 예전 문구가 그대로였다. 변환 스크립트는 성공을 출력했다
- 분석: 두 가지가 겹쳤다. (1) 변환 스크립트는 "출력 파일이 있으면 성공"으로 판단했는데, 브라우저가 실패해도 예전 PDF가 남아 있었다. (2) 브라우저가 실패한 원인은 이 세션을 띄운 앱에서 물려받은 Windows 호환성 환경변수 `__COMPAT_LAYER`였다. 환경변수를 반씩 나눠 가며 실행하는 이분 탐색으로 찾았다
- 수정: 변환 전에 예전 PDF를 지우고, 브라우저에 넘기는 환경에서 `__COMPAT_LAYER`와 Chromium 계열 앱 변수를 뺀다
- 함께 찾은 것: 문구 일괄 수정 스크립트가 (1) 문서용 빈 줄 정리를 코드에도 적용해 함수 사이 빈 줄을 줄였고 (2) Windows에서 파일을 CRLF로 써서 셸 스크립트가 깨질 수 있었다. 빈 줄 정리는 마크다운에만 적용하고 항상 LF로 쓰도록 고친 뒤, 코드 파일은 마지막 커밋에서 다시 적용했다
- 배운 점: "성공 메시지"가 아니라 결과물(PDF 내용, diff)을 직접 확인해야 결함이 보인다. 계약 검사도 이 작업 중 API 설명 문구 변경을 잡아냈다
- CI에서 다시 드러난 것: 새 문구 검사가 PR #40의 CI에서 실패했다. Linux의 git은 한글 파일 이름을 따옴표와 8진수 이스케이프로 감싸 출력해서, PDF 제외 규칙에 걸리지 않고 파일도 열지 못했다. 로컬 git은 한글을 그대로 출력해서 몰랐다. `core.quotepath=true`로 로컬에서 재현한 뒤 `git ls-files -z`로 고쳤다

### 사례 12: [테스트 결함] 공고 상세 SSE 테스트가 가끔 실패함
- Issue: #38
- 발견: `JobPostings.test.tsx`를 반복 실행하면 가끔 1개가 실패했다. Issue에 적힌 "[REQ-JD-02] 다른 공고의 이벤트에는 다시 조회하지 않는다" 말고도, 동시에 6개씩 돌리자 "분석 중이면 안내를 보여 주고 SSE로 완료 이벤트가 오면 역량을 보여 준다"가 `expect(source.closed).toBe(true)`에서 `expected false to be true`로 실패했다
- 분석: 테스트는 화면 문구가 보이면(`findByText`) SSE 구독도 끝났다고 가정했다. 그런데 구독과 해제는 effect에서 일어나고, `findByText`는 DOM이 바뀌는 순간 끝나므로 effect가 아직 실행되지 않았을 수 있다. 그 순간에 `FakeEventSource.latest()`를 부르면 인스턴스가 없어 실패하고, 완료 후에는 스트림이 아직 닫히지 않은 상태를 본다. 구현은 문제없다(구독 전 변화는 연결 시 다시 조회해서 맞춘다). 확인 방법으로 훅의 구독과 해제를 5ms 늦추는 임시 변경을 넣자 원래 테스트 4개가 매번 "열린 EventSource가 없습니다"로 실패했고, 고친 테스트는 모두 통과했다
- 수정: 테스트에 `subscribed()`(구독이 생길 때까지 `waitFor`) 도우미를 두고 `latest()`를 쓰는 4곳을 바꿨다. 스트림이 닫혔는지도 `waitFor`로 확인한다. 기대값은 바꾸지 않았다
- 재검증: 같은 파일을 순차 30회, 6개 동시 실행 6회(36회) 반복해 모두 통과
- 배운 점: effect가 만드는 부수 효과(구독, 타이머, 정리)는 화면 문구로 대신 확인하지 않고 그 효과 자체를 기다린다

### 사례 13: [실제 결함] 질문 생성 중복 검사가 공백만 다른 질문을 통과시킴
- Issue: #35
- 발견: #8 공고 구현 중 워커가 보고. "협업 경험을 말해 주세요"와 "협업  경험을 말해 주세요"(공백 두 칸)가 서로 다른 질문으로 통과했다
- 분석: llm 작업의 중복 검사가 앞뒤 공백 제거와 소문자 변환만 하고 내부의 연속 공백, 줄바꿈, 탭은 그대로 비교했다. 공고 모듈의 QuestionSetService가 한 번 더 검사해서 실제로는 막히고 있었지만, 다른 모듈이 같은 작업을 쓰면 다시 생길 수 있었다
- 수정: 중복 판단 키를 "앞뒤 공백 제거, 연속 공백을 한 칸으로, 소문자"로 정규화. 같은 함수를 쓰는 역량 이름 중복 검사도 함께 고쳐졌다. 띄어쓰기 위치가 다른 것("코드 리뷰"와 "코드리뷰")은 다른 질문으로 둔다
- 재검증: 공백 변형 5종, 대소문자, 역량 이름 테스트 추가(구현 전 5개 실패 확인 후 통과)
- 배운 점: 같은 규칙을 두 모듈에서 따로 검사하면 한쪽만 고쳐지기 쉽다. 작업 정의 쪽(llm)을 기준으로 삼는다

### 사례 14: [환경 결함] 여러 작업 폴더에서 동시에 E2E를 돌리면 서로의 DB를 지움
- Issue: #45
- 발견: PR #44 작업 중 로컬 E2E에서 백엔드가 시작하다가 `relation "users" does not exist`로 죽었다. 같은 시각 다른 워커가 자기 작업 폴더에서 E2E를 돌리고 있었고, compose 로그에 네트워크와 볼륨 생성이 두 번씩 찍혀 있었다
- 분석: `docker-compose.yml`의 프로젝트 이름(`ai-mock-interview`)과 DB 포트 5433, 백엔드 8080, 프론트 3000이 모두 고정이라 모든 작업 폴더가 같은 컨테이너와 볼륨을 썼다. 한 실행이 시작할 때 `down -v`로 DB를 지우면, Flyway를 마친 다른 실행의 DB가 사라졌다. 사람이 한 명일 때는 드러나지 않고 에이전트 여러 명이 병렬로 일하면서 드러난 결함이다
- 수정: `scripts/e2e.sh`가 작업 폴더 경로의 해시로 슬롯(0부터 99)을 정하고 compose 프로젝트 이름과 DB, 백엔드, 프론트 포트를 슬롯에서 만든다. compose 명령은 모두 `-p <프로젝트>`로 그 실행의 프로젝트만 대상으로 하고, 백엔드에는 `SPRING_DATASOURCE_URL`로 그 DB 포트를 넘긴다. `docker-compose.yml`의 DB 포트는 `DB_PORT`(기본 5433)로 바꿀 수 있게 했다. 로컬 개발용 `docker compose up`과 CI는 예전 값 그대로다. DB 포트도 사용 중인지 먼저 검사한다
- 재검증: 이 작업 폴더와 `git worktree add`로 만든 임시 작업 폴더에서 동시에 `scripts/e2e.sh`를 실행해 둘 다 15개 통과(프로젝트와 포트가 서로 다름, 같은 시각 다른 워커의 Testcontainers DB도 그대로). DB 포트를 미리 차지해 두면 1초 안에 "DB 포트 25415 을(를) 이미 다른 프로세스가 쓰고 있습니다"로 멈추고 컨테이너를 만들지 않았다
- 배운 점: 병렬 에이전트 환경에서는 공유 자원(컨테이너 이름, 볼륨, 포트)이 고정값이면 결함이 된다. 작업 폴더에서 이름을 만들어 나눈다

### 사례 15: [결함 주입 FI-2] 꼬리 질문 상한 비교를 `<`에서 `<=`로 바꿈
- Issue: #9
- 주입: `interview.domain.InterviewRules.nextStep`의 `answeredFollowUpIndex < maxFollowUps`를 `<=`로 바꿨다(꼬리 질문 3회 생성)
- 결과: 단위 테스트 3개와 통합 테스트 2개가 실패했다
  - `InterviewRulesTest` "REQ-ITV-03 꼬리 질문은 질문당 최대 2회, 두 번째 꼬리 질문에 답하면 3회째는 만들지 않고 다음 질문으로 간다": expected `NEXT_QUESTION` but was `FOLLOW_UP`
  - 같은 파일의 "마지막 질문의 두 번째 꼬리 질문에 답하면 면접을 끝낸다"(expected `COMPLETE`), "꼬리 질문 상한을 0으로 두면 꼬리 질문 없이 진행한다"(expected `NEXT_QUESTION`)
  - `InterviewFlowIntegrationTest` "REQ-ITV-03 꼬리 질문은 질문당 2회까지만 만들고 ..."(현재 위치가 (2, 0)이 아니라 (1, 3)), "REQ-ITV-07 마지막 질문에 답하면 COMPLETED가 되고 ..."(9번 답해도 진행 중)
- 되돌린 뒤 모두 통과. 결함 주입 PR은 따로 만들지 않고 로컬에서 예행했다

### 사례 16: [실제 결함] 면접을 시작한 뒤 시작 화면으로 돌아오면 "시작하는 중"에서 멈춤
- Issue: #9
- 발견: E2E S2(질문 생성 실패 후 "다시 시작하기")가 `getByRole('button', { name: '면접 시작' })`을 찾지 못하고 30초 타임아웃으로 실패했다. 스크린샷의 버튼은 비활성화된 "시작하는 중…"이었다
- 분석: 이 프로젝트의 Next.js 16.5는 `cacheComponents`가 켜져 있어 떠난 화면을 언마운트하지 않고 React `<Activity>`로 숨긴다(`node_modules/next/dist/docs`의 Preserving UI state). 시작 성공 후 `router.push`로 떠날 때 `pending=true`가 그대로 남았고, 같은 화면으로 돌아오자 그 상태가 다시 보였다. 숨겨진 화면이 DOM에 남으므로 고정 `id`(`answer` 등)도 여러 화면에서 겹칠 수 있다
- 수정: 문서가 권하는 대로 `useLayoutEffect` 정리 함수에서 제출 중 상태와 오류를 초기화하고, 폼 요소 id는 `useId`로 만든다. `<Activity mode="hidden">`에서 다시 보이게 하는 단위 테스트를 추가했다(정리 함수를 빼면 실패함을 확인)
- 함께 찾은 것: 가짜 LLM 시나리오는 서버 전체에 걸려서, 시나리오를 바꾸는 E2E 파일(공고, 면접)이 동시에 돌면 서로의 LLM 호출이 시나리오 횟수를 소비해 공고 S1이 실패했다. 면접 E2E를 별도 Playwright 프로젝트로 나눠 다른 테스트가 끝난 뒤에 돌게 했다
- 배운 점: 이 Next.js에서는 "화면을 떠나면 상태가 사라진다"고 가정하지 않는다. 다른 공고 화면(`JobPostingForm` 등)도 같은 패턴이므로 확인이 필요하다

### 사례 17: [결함 주입 FI-3] 채점 파서가 "4점" 문자열을 4로 받아들임
- Issue: #10
- 주입: `llm.domain.OutputSchema.Int32.validate`가 숫자로 시작하는 문자열을 그 숫자로 통과시키고, `AnswerScoringTask.toOutput`이 문자열 점수의 앞자리 숫자를 읽게 바꿨다
- 결과: 단위 테스트 4개와 통합 테스트 3개가 실패했다
  - `LlmTasksTest`, `OutputSchemaTest`의 문자열 점수 거부 테스트(`"4"`, `"4점"` 두 경우씩)
  - `EvaluationLlmRoutingIntegrationTest` "문자열 점수 4점이 재요청에서도 오면 받아들이지 않고 EVAL_FAILED"(EVALUATED가 됨)와 파라미터화 테스트의 `"4"`, `"4점"` 경우(재요청 없이 그 점수를 저장해 요청 수가 1)
- 확인한 것: 점수 형식은 게이트웨이의 출력 스키마가 먼저 막고 재요청한다. 평가 모듈의 `ScoreCalculator.requireValidScore`는 정수 범위만 한 번 더 본다(정수로 바뀐 뒤라 문자열은 볼 수 없다). 두 단계 중 어느 쪽이 막는지를 통합 테스트의 요청 수(2회)로 고정했다
- 되돌린 뒤 모두 통과. 결함 주입 PR은 따로 만들지 않고 로컬에서 예행했다

### 사례 18: [테스트 결함] E2E에서 이용권 잔액을 읽는 도우미가 가끔 undefined를 돌려줌
- Issue: #10
- 발견: 평가 실패 후 재평가 E2E의 마지막 단계 `expect(await creditBalance(page)).toBe(balance)`가 `Received: undefined`로 실패했다. 화면의 리포트는 정상이었다
- 분석: E2E는 액세스 토큰을 5초로 둔다(`E2E_ACCESS_TOKEN_TTL`). 도우미는 `page.request`로 `/api/me`를 직접 불러서 화면의 자동 갱신(`auth-fetch.ts`)을 거치지 않는다. 테스트가 5초를 넘기면 401 본문을 읽어 `creditBalance`가 없었다. #9의 테스트는 5초 안에 끝나서 드러나지 않았다
- 수정: 401이면 브라우저에서 같은 출처로 `/api/auth/refresh`를 부른 뒤 다시 읽고, 응답 코드가 200인지 먼저 확인한다
- 배운 점: 화면을 거치지 않는 API 호출 도우미는 토큰 갱신을 따로 챙긴다. 응답 본문을 읽기 전에 상태 코드를 단언하면 원인이 바로 보인다

### 사례 19: [테스트 결함] 속성 기반 테스트가 한 번도 실행되지 않았는데 통과로 보임
- Issue: #15
- 발견: 답변 지표의 결정성 속성 테스트(`AnswerAnalyzerPropertyTest`)를 쓰고 `--tests '*AnswerAnalyzerProperty*'`로 돌리자 "No tests found"가 나왔다. 클래스 전체 패턴으로 돌렸을 때는 BUILD SUCCESSFUL이라 통과한 줄 알았다
- 분석: 테스트 메서드를 `fun ...() = runBlocking { checkAll(...) }`로 썼다. `runBlocking`이 `checkAll`의 반환값(Unit이 아님)을 돌려주므로 메서드 반환형이 void가 아니고, JUnit은 void가 아닌 메서드를 테스트로 보지 않고 조용히 건너뛴다
- 수정: 반환형을 `: Unit`으로 적었다(기존 `PiiMaskerPropertyTest`와 같은 방식). 테스트 결과 XML에 클래스가 생기고 3개가 실행되는 것을 확인했다
- 배운 점: 새 테스트 클래스는 결과 파일(`build/test-results`)에 실제로 나타나는지 확인한다. "실패가 없음"과 "실행됨"은 다르다

### 사례 20: [테스트 결함] 가짜 LLM 요청 기록이 다른 테스트 클래스에서 넘어와 "LLM을 부르지 않는다" 테스트가 실패함
- Issue: #15
- 발견: 전체 통합 테스트에서 `EvaluationIntegrationTest`의 "질문을 모두 건너뛰면 LLM을 부르지 않고 0점 D로 평가한다"가 채점 요청 2건이 있다며 실패했다. 그 클래스만 돌리면 통과했다
- 분석: 가짜 LLM 빈은 모든 통합 테스트가 공유하고 받은 요청을 기록한다. 이 테스트 클래스는 끝날 때만 기록을 비웠고, 새로 추가한 `AnswerMetricsIntegrationTest`는 기록을 비우지 않아서 그 클래스가 먼저 돌면 채점 요청이 남았다
- 수정: 요청 기록을 확인하는 클래스는 시작할 때도 비우고, 새 클래스도 끝날 때 비운다. 기대값은 바꾸지 않았다
- 배운 점: 공유 빈의 상태를 확인하는 테스트는 앞 테스트가 정리했다고 가정하지 않고 스스로 시작 상태를 만든다 (테스트 전략 1장 "테스트는 서로 독립적이다")

### 사례 21: [결함 주입] FI-5 파기 기준을 하루 일찍 지우도록 바꿈
- Issue: #17
- 주입: `RetentionPolicy.isOriginalExpired`의 비교 `toDays() > LAST_RETAINED_DAY`를 `>=`로 바꿈(29일째부터 파기, 하루 일찍 삭제)
- 결과: 단위 `RetentionPolicyTest` 5개 중 2개("29일 23시 59분 59초까지는 원본을 보관한다", "29일 정각은 아직 보관한다")와 통합 `ResumePurgeIntegrationTest`의 경계 테스트("29일 23시 59분 59초에는 원본이 남고 30일 정각에 지워진다")가 실패. 하루 일찍 지운 원본을 경계 테스트가 잡았다
- 되돌린 뒤 모두 통과

### 사례 22: [결함 주입 FI-6] 공유 링크 열람에서 만료 검사를 뺌
- Issue: #18
- 주입: `ShareLinkService.open`이 링크 상태(만료, 취소)를 보지 않고 취소 여부만 보게 바꿨다
- 결과: 통합 테스트 1개가 실패했다. `ShareLinkIntegrationTest` "REQ-SHR-03 만료 시각 직전까지는 열리고 정각부터는 410 SHARE_EXPIRED"가 `expected:<410> but was:<200>`. 순수 함수 `ShareLinkPolicyTest`는 통과했다(규칙 자체는 그대로이고 서비스가 규칙을 부르지 않는 결함이라서). 그래서 경계값은 순수 함수와 API 양쪽에서 검증한다
- 되돌린 뒤 모두 통과. 결함 주입 PR(테스트 전략 6장)은 이 PR이 병합된 뒤 같은 방식으로 만든다

### 사례 23: [실제 결함] 면접 기록을 지우면 하루 면접 시작 상한을 우회할 수 있음
- Issue: #67
- 발견: #17(PR #66)에서 면접 기록 삭제를 만들며 워커가 확인. 하루 시작 상한(REQ-LLM-06, 10회)을 `interviews` 행 수로 세는데, 기록을 지우면 행이 사라져 같은 날 다시 시작할 수 있었다
- 재현: 오늘 시작한 면접 10개를 모두 지운 뒤 11번째 시작이 429가 아니라 202. 일부만 지운 경우, 내 데이터 전체 삭제도 같았다(테스트 4개 실패 확인)
- 수정: 시스템 실패(FAILED)가 아닌 면접을 지울 때 사용자와 시작 시각만 `deleted_interview_starts`에 남기고, 상한은 남은 면접과 이 기록을 합쳐 센다. 내용(질문, 답변)은 남기지 않고 탈퇴하면 함께 지워진다. 함께 탈퇴한 사용자의 열린 SSE 연결을 끊었다
- 배운 점: 데이터를 지울 수 있게 하는 기능을 더할 때는 그 데이터를 세는 규칙(상한, 통계)이 무엇인지 함께 찾는다

### 사례 24: [환경 결함] 한글 테스트 이름이 길어 Linux CI에서만 컴파일이 실패함
- Issue: #83 / PR: #85
- 발견: 로컬(Windows)에서는 `scripts/verify.sh --e2e`가 통과했는데 CI의 backend 잡이 `compileTestKotlin`에서 `error while writing ...CreditLedgerPropertyIntegrationTest$REQ-CRD-01 ... $1$1$invokeSuspend$$inlined$groupingBy$1.class (Permission denied)`로 실패했다
- 분석: 속성 기반 테스트 이름에 REQ-ID 두 개와 설명을 더하자, Kotlin이 테스트 함수 안의 람다마다 만드는 클래스 파일 이름이 255바이트를 넘었다. 한글은 UTF-8로 글자당 3바이트다. Linux 파일 시스템은 파일 이름 255바이트 제한이 있고 Windows(NTFS)는 255글자라 로컬에서는 드러나지 않았다
- 수정: 테스트 이름을 줄였다(생성된 가장 긴 클래스 파일 이름 219바이트). 단언은 그대로다
- 배운 점: 람다를 품은 테스트(속성 기반, 동시성)의 한글 이름은 짧게 쓴다. 로컬이 Windows여도 CI(Linux)의 제한이 기준이다

### 사례 25: [실제 결함] 실제 Claude 응답에 가운뎃점이 들어가 화면 문구 규칙을 어김
- Issue: #87
- 발견: 실제 키로 로컬 실행(`scripts/run-local.sh --real`)해 예시 공고를 분석하자 역량 설명에 "주문"과 "결제" 사이, "발견"과 "정의" 사이에 가운뎃점이 들어간 문장이 나왔다. 가짜 LLM의 정해진 응답에는 이런 문자가 없어서 단위, 통합, E2E 테스트가 모두 통과한 상태였다
- 분석: 문구 규칙은 저장소 파일, 커밋, PR 제목만 검사했고 실행 중에 AI가 만든 문장은 검사 대상이 아니었다. 프롬프트에도 문구 규칙이 없었다
- 수정: 프롬프트 공통 머리말에 문구 규칙을 넣고 모든 작업의 프롬프트 버전을 올렸다. 모델이 어겨도 남지 않게 게이트웨이가 출력 변환 직후 AI 문장 필드를 `llm.domain.PlainTextRules`로 정리한다(가운뎃점, 긴 대시, 화살표는 쉼표, 이모지는 삭제, 기준은 `scripts/text/plain_text.py`와 같은 문자 범위). 역량 이름 참조 필드와 사용자 입력은 바꾸지 않는다
- 재검증: 가짜 LLM에 `decorated-text` 시나리오(모든 AI 문장에 금지 문자를 섞음)를 더했다. 정리 단계를 빼고 돌리면 게이트웨이 단위 테스트 4개와 통합 테스트(공고, 이력서, 부족 역량, 면접, 채점 전체)가 실패하고, 넣으면 저장된 열 12개와 API 응답에 금지 문자가 남지 않는다. 정리 함수는 속성 기반 테스트로 금지 문자 없음과 두 번 적용해도 같음을 확인했다
- 배운 점: 가짜 LLM은 우리가 예상한 응답만 돌려주므로, 실제 모델의 버릇(문장 부호, 이모지)에서 생기는 결함은 드러내지 못한다. 실제 응답에서 본 형태를 가짜 시나리오로 옮겨 회귀 테스트로 남긴다

## 결함 주입 실험 결과 (Issue #22)

테스트 전략 6장의 결함을 하나씩 넣은 PR을 main 기준으로 만들고, CI가 실패해 브랜치 보호 규칙이 병합을 막는지 확인했다. 결함 주입 PR은 결과를 코멘트로 남기고 병합하지 않고 닫았다. 브랜치(`fault/fi-<번호>`)는 기록을 위해 남겼다. 2026-12-06, main `82e4ce1` 기준.

| FI | 넣은 결함 | PR | CI 실행 | 실패한 검사 | 실패한 테스트 | 대표 테스트 (기대값, 실제값) | 병합 차단 | 예행 기록 |
|----|-----------|----|---------|-------------|---------------|------------------------------|-----------|-----------|
| FI-1 | 지갑 행 잠금(`@Lock(PESSIMISTIC_WRITE)`) 제거 | [#58](https://github.com/codes-gy/ai-mock-interview/pull/58) | [47315624445](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315624445) | backend (통합) | 통합 1 / 244 | `CreditServiceIntegrationTest` REQ-CRD-03 잔액 1개에서 동시에 면접 시작 2건 (`1`, `2`) | BLOCKED | 위 "결함 주입 FI-1" 절 |
| FI-2 | 꼬리 질문 상한 `<`를 `<=`로 | [#59](https://github.com/codes-gy/ai-mock-interview/pull/59) | [47315675710](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315675710) | backend (단위), e2e | 단위 3 / 657, E2E 1 | `InterviewRulesTest` REQ-ITV-03 두 번째 꼬리 질문 뒤 3회째 없이 다음 질문 (`NEXT_QUESTION`, `FOLLOW_UP`) | BLOCKED | 사례 15 |
| FI-3 | 출력 스키마와 채점 파서가 `"4점"`을 4로 받음 | [#60](https://github.com/codes-gy/ai-mock-interview/pull/60) | [47315749301](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315749301) | backend (단위) | 단위 4 / 657 | `LlmTasksTest`, `OutputSchemaTest` REQ-LLM-03 문자열 점수 거부 (거부 사유 있음, 없음) | BLOCKED | 사례 17 |
| FI-4 | LLM 입력 필터에서 마스킹 호출 누락 | [#61](https://github.com/codes-gy/ai-mock-interview/pull/61) | [47315821055](https://github.com/codes-gy/ai-mock-interview/actions/runs/47315821055) | backend (단위) | 단위 1 / 657 | `PiiMaskingInputFilterTest` REQ-PII-01 데이터 영역의 텍스트를 가림 (마스킹본, 원문) | BLOCKED | 위 "결함 주입 FI-4" 절 |
| FI-5 | 파기 기준 `>`를 `>=`로 (하루 일찍 파기) | [#76](https://github.com/codes-gy/ai-mock-interview/pull/76) | [47349557728](https://github.com/codes-gy/ai-mock-interview/actions/runs/47349557728) | backend (단위, 통합) | 단위 2 / 725, 통합 1 / 326 | `RetentionPolicyTest` REQ-RET-01 29일 정각은 아직 보관 (`false`, `true`), `ResumePurgeIntegrationTest` 29일 23시 59분 59초에는 원본이 남음 (`0`, `1`) | BLOCKED (뒤에 main이 바뀌어 BEHIND) | 사례 21 |
| FI-6 | 공유 링크 열람에서 만료 검사 제거 | [#77](https://github.com/codes-gy/ai-mock-interview/pull/77) | [47349601197](https://github.com/codes-gy/ai-mock-interview/actions/runs/47349601197) | backend (통합) | 통합 1 / 326 | `ShareLinkIntegrationTest` REQ-SHR-03 만료 시각 정각부터 410 (`410`, `200`) | 필수 검사 실패, CI 종료 때 이미 BEHIND | 사례 22 |

관찰

- 네 결함 모두 의도한 테스트에서만 실패했다. 엉뚱한 곳에서 실패한 테스트는 없었다. FI-2의 E2E 실패(S1에서 꼬리 질문 2개 뒤 다음 질문이 나오지 않음)도 같은 결함이 원인이고 PR 본문에 미리 적어 둔 것이다
- (FI-1부터 4 당시) backend 잡은 단위 테스트가 실패하면 통합 테스트 단계를 건너뛰었다. 그래서 FI-2, 3, 4는 예행 때 함께 실패한 통합 테스트(FI-2 2개, FI-3 3개, FI-4 `PiiMaskingGatewayIntegrationTest` 5개)가 CI에서는 실행되지 않았다. 반대로 FI-1은 단위 테스트에 잡는 테스트가 없어 통합 단계에서야 잡혔다
- FI-1에서 면접 시작 API의 동시성 테스트(REQ-ITV-01)는 통과했다. 같은 사용자의 동시 시작은 진행 중 면접 부분 유일 인덱스가 먼저 막기 때문이다. 이용권 차감의 행 잠금은 이용권 모듈 자체의 동시성 테스트가 지킨다(방어가 두 겹)
- contract 잡은 backend에 의존(`needs: backend`)해서 네 PR 모두 건너뛰었다. 결함 주입 PR의 문구 규칙은 같은 스크립트(`scripts/text/plain_text.py`)로 저장소 전체, PR 제목, 커밋 메시지를 로컬에서 확인했고 위반은 0건이었다
- 병합 차단은 `gh pr view <번호> --json mergeStateStatus`가 네 PR 모두 `BLOCKED`였다

FI-5, FI-6 (2026-12-06, main `872a9a5` 기준, CI 보강 #65 이후)

- CI가 바뀌어(#64) 단위 테스트가 실패해도 통합 테스트까지 실행된다. FI-5는 단위 2개와 통합 1개가 한 번의 실행에서 함께 보였다. 예행(사례 21)과 같은 3개다
- 문구 규칙 검사도 frontend 잡으로 옮겨져, backend가 실패한 결함 주입 PR에서도 저장소 파일과 PR 제목, 커밋 메시지 검사가 실제로 돌아 통과했다(FI-1부터 4는 contract가 건너뛰어져 로컬에서 확인했었다)
- FI-6은 순수 함수 `ShareLinkPolicyTest`가 아니라 API 경계 테스트가 잡았다. 규칙은 그대로이고 서비스가 규칙을 부르지 않는 결함이라서, 경계값을 순수 함수와 API 양쪽에서 검증하는 이유가 된다. E2E S3는 취소만 보므로 이 결함으로는 실패하지 않았다
- 병합 차단: 보호 규칙은 필수 검사 4개와 최신 브랜치(strict)를 요구한다. FI-5는 CI가 끝난 직후 BLOCKED였고, 두 PR 모두 그 사이 main이 바뀌어(#75) BEHIND로 보였다. 어느 쪽이든 필수 검사 backend가 실패해 병합할 수 없다
- 테스트 전략 6장의 결함 주입 FI-1부터 FI-6을 모두 마쳤다. 여섯 결함 모두 의도한 테스트에서만 실패했고 병합이 막혔다

## 재사용 사례

같은 하네스로 처리한 작은 작업과 보조 도구는 [제출 문서 5.4절](09-submission.md#54-같은-하네스를-다른-작은-작업에-재사용한-사례)에 정리했다.

## 자동화 실행 결과

PR 이벤트로 도는 자동 리뷰는 PR #79(Secret 등록 후 병합)에서 추가했고, 이벤트 기반 자동 수정은 구현하지 않았다. CI, 배포, 변이 워크플로와 병합 스크립트의 결과는 [제출 문서 4.5절과 5.5절](09-submission.md#55-ci-검증-결과)에 있다.

## 회고
