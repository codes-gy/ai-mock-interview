# 배포 안내

| 항목 | 내용 |
|------|------|
| 관련 Issue | #11 |
| 관련 문서 | [아키텍처 설계서 7장](02-architecture.md#7-배포), [기술 결정 기록](06-decisions.md) ADR-003, ADR-010, ADR-012 |
| 자동화 | `.github/workflows/deploy.yml` (백엔드), Vercel Git 연동 (프론트), `scripts/smoke.sh` (배포 후 확인) |

> 계정 생성, 결제, 비밀 값 입력은 사람이 한다. 비밀 값(API 키, JWT 서명 키, DB 비밀번호)은 이 문서, 저장소, 이슈, PR 어디에도 적지 않는다. 아래 명령의 `<...>`는 직접 채운다.

---

## 1. 구성 요약

| 대상 | 방식 | 언제 배포되나 |
|------|------|---------------|
| 백엔드 | `deploy.yml`이 `backend/Dockerfile` 이미지를 Heroku Container Registry에 올리고 릴리스 | `main`에 push된 커밋의 CI가 성공한 뒤 (수동: Actions에서 Deploy 실행) |
| DB | Heroku Postgres Essential. 앱이 시작할 때 Flyway가 마이그레이션 | 백엔드 릴리스와 함께 |
| 프론트 | Vercel Git 연동. `main`은 운영, PR은 미리보기 | `main` push 즉시 (CI와 별개) |

`deploy.yml`은 필요한 설정이 없으면 실패하지 않고 단계 요약에 "배포 건너뜀: 설정 필요"를 남긴다. 아래 2장을 끝내면 다음 `main` 커밋부터 자동으로 배포된다.

## 2. 처음 한 번 할 일 (순서대로)

### 2.1 Heroku 앱

```bash
heroku login
heroku create <앱 이름> --region us          # 예: mock-interview-api
heroku stack:set container -a <앱 이름>       # Dockerfile 이미지로 배포
heroku addons:create heroku-postgresql:essential-0 -a <앱 이름>   # DATABASE_URL이 자동으로 생긴다
heroku ps:type web=basic -a <앱 이름>          # 잠들지 않는 Basic dyno (첫 릴리스 뒤에 실행해도 된다)
heroku apps:info -a <앱 이름>                  # Web URL 확인 (이름 뒤에 무작위 꼬리가 붙는다)
```

확인: `heroku config -a <앱 이름>`에 `DATABASE_URL`이 보이고, `heroku stack -a <앱 이름>`이 `container`다.

### 2.2 Heroku Config Vars

이름은 `backend/src/main/resources/application.yml`과 `backend/.env.example`이 기준이다.

| 이름 | 값 | 필수 |
|------|-----|------|
| `JWT_SECRET` | 32자 이상 무작위 값. 예: `openssl rand -base64 48`로 만들어 바로 넣는다 | 필수 (없으면 앱이 시작되지 않음) |
| `PROXY_SECRET` | 32자 이상 무작위 값. Vercel에도 같은 값을 넣는다(2.3). 백엔드에 없거나 짧으면 앱이 시작되지 않는다. Vercel에만 빠지면 접속자를 구별하지 못해 가입이 1시간에 5명에서 막힌다 | 필수 |
| `APP_FRONTEND_ORIGIN` | Vercel 운영 주소. 예: `https://<프로젝트>.vercel.app` (끝의 `/` 없이) | 필수 |
| `LLM_PROVIDER` | `fake` 또는 `real` | 필수 |
| `ANTHROPIC_API_KEY` | Claude API 키 | `real`일 때만 (없으면 시작 실패) |
| `LLM_DAILY_COST_LIMIT_USD` | 서비스 전체 하루 추정 비용 상한(달러). 기본 5, 0이면 새 AI 작업을 모두 막는다. Claude 콘솔의 사용 한도도 함께 건다 | 선택 |
| `DEMO_ACCOUNT_ENABLED` | `true` (심사자 데모 로그인, 스모크 테스트의 SSE 확인에 필요) | 권장 |
| `ADMIN_EMAILS` | 운영자 이메일, 쉼표 구분 | 선택 |
| `DATABASE_URL` | Heroku Postgres가 자동으로 넣는다. 직접 고치지 않는다 | 자동 |

넣지 않는 값: `LLM_FAKE_CONTROL_ENABLED`(E2E 전용), `APP_AUTH_COOKIE_SECURE`(운영은 기본값 `true`), `SPRING_DATASOURCE_URL`(있으면 `DATABASE_URL` 변환이 꺼진다), `PORT`(Heroku가 넣는다).

```bash
heroku config:set -a <앱 이름> JWT_SECRET="$(openssl rand -base64 48)"
heroku config:set -a <앱 이름> APP_FRONTEND_ORIGIN=https://<프로젝트>.vercel.app LLM_PROVIDER=fake DEMO_ACCOUNT_ENABLED=true
heroku config:set -a <앱 이름> ANTHROPIC_API_KEY=<키>   # real일 때만. 셸 기록에 남지 않게 주의
```

확인: `heroku config -a <앱 이름>`에 이름이 모두 보인다(값은 화면 밖으로 옮기지 않는다).

### 2.3 Vercel 프로젝트

1. Vercel에서 GitHub 저장소를 가져온다(Import)
2. Root Directory = `frontend`, Framework = Next.js (자동 인식)
3. Environment Variables(Production, Preview): `BACKEND_URL` = 2.1에서 확인한 Heroku Web URL (끝의 `/` 없이), `PROXY_SECRET` = Heroku에 넣은 것과 같은 값(Sensitive로 저장)
4. Deploy

`BACKEND_URL`은 빌드할 때 rewrites에 들어간다. 바꾸면 Vercel에서 다시 배포해야 반영된다.

확인: `https://<프로젝트>.vercel.app/api/health`가 Heroku 앱을 거쳐 응답한다(첫 백엔드 릴리스 전에는 502).

### 2.4 GitHub Secrets와 Variables

```bash
heroku authorizations:create -d "github-actions deploy"   # 배포용 장기 토큰. 출력된 Token을 아래에 바로 넣는다
gh secret set HEROKU_API_KEY                               # 프롬프트에 토큰을 붙여 넣는다 (명령줄 인자로 넘기지 않는다)
gh variable set HEROKU_APP_NAME --body <앱 이름>
gh variable set FRONTEND_URL --body https://<프로젝트>.vercel.app
```

확인: `gh secret list`에 `HEROKU_API_KEY`, `gh variable list`에 `HEROKU_APP_NAME`, `FRONTEND_URL`이 보인다.

### 2.5 첫 배포

`gh workflow run deploy.yml` (또는 Actions 화면에서 Deploy 실행). 이후에는 `main` 병합마다 CI 성공 뒤 자동으로 돈다.

확인: 실행 요약에 "백엔드 배포"와 Heroku 릴리스 번호가 나오고 스모크 테스트 단계가 통과한다. 첫 릴리스 뒤 `heroku ps:type web=basic -a <앱 이름>`을 아직 안 했다면 지금 한다.

## 3. 배포 후 확인 (스모크 테스트)

`deploy.yml`이 릴리스 뒤 자동으로 실행한다. 직접 돌릴 때:

```bash
scripts/smoke.sh https://<프로젝트>.vercel.app https://<Heroku Web URL>
SMOKE_WAIT_SECONDS=180 scripts/smoke.sh <프론트> <백엔드>   # 앱이 막 재시작했을 때
```

| 확인 항목 | 실패하면 |
|-----------|----------|
| 프론트 첫 화면 200 | Vercel 배포 상태 확인 |
| 백엔드 `/api/health` UP, db UP | `heroku logs --tail -a <앱 이름>` |
| 프론트를 거친 `/api/health` UP, db UP | Vercel `BACKEND_URL` 확인 후 재배포 |
| 프론트를 거친 `/api/system/info` | 위와 같음 |
| 데모 로그인 후 프론트를 거친 `/api/events`에서 15초 안에 이벤트 수신 | 아래 4장 "SSE가 오지 않음" (ADR-003 검증 항목) |

로컬에서 같은 검사를 하려면 `KEEP_UP=1 scripts/e2e.sh`로 서버를 띄운 뒤 첫 줄에 나온 프론트, 백엔드 포트로 `scripts/smoke.sh http://localhost:<프론트 포트> http://localhost:<백엔드 포트>`를 실행한다.

## 4. 자주 나는 오류

| 증상 | 원인 | 대응 |
|------|------|------|
| H12 Request timeout | 첫 응답까지 30초를 넘김 | LLM 작업은 비동기(202 후 SSE)여야 한다(ADR-012). 동기 경로에서 LLM을 부르고 있지 않은지 확인 |
| H14 No web processes running | dyno가 0개이거나 이미지 릴리스 전 | `heroku ps -a <앱 이름>`, `heroku ps:scale web=1 -a <앱 이름>`, 배포 워크플로 로그 확인 |
| H10 App crashed, 로그에 `JWT_SECRET` | Config Var 누락 | 2.2 표의 필수 값 확인 |
| 로그에 `DATABASE_URL 형식이 올바르지 않습니다` 또는 연결 실패 | `DATABASE_URL`을 손으로 고쳤거나 `SPRING_DATASOURCE_URL`이 함께 있음 | `SPRING_DATASOURCE_URL`을 지우고 `DATABASE_URL`은 애드온이 준 값을 쓴다(SSL은 변환 코드가 `sslmode=require`로 붙인다) |
| 로그인, 등록 같은 POST가 403 FORBIDDEN | Origin 검사: 브라우저 출처가 `APP_FRONTEND_ORIGIN`과 다름 | 운영 주소와 정확히 같게(스킴 포함, 끝의 `/` 없이). Vercel 미리보기 주소는 출처가 달라 POST가 막힌다(쉼표로 여러 개 허용 가능) |
| 여러 사람이 가입하면 곧 429 | Vercel의 `PROXY_SECRET`이 없거나 Heroku와 다름 | 같은 값으로 맞추고 Vercel을 재배포한다. 한쪽만 바꾸면 안 된다 |
| 프론트에서 `/api/**`가 502, 404 | Vercel `BACKEND_URL`이 없거나 틀림 | 값 확인 후 Vercel 재배포 |
| SSE가 오지 않음(스모크 5번 실패) | 프록시가 스트림을 버퍼링하거나 끊음 | ADR-003의 대안(브라우저가 Heroku `/stream`에 직접 연결)을 검토. 화면은 조회 API 주기 호출로 동작은 계속된다 |
| R14 Memory quota exceeded | 메모리 설정이 dyno보다 큼 | 이미지의 `JAVA_TOOL_OPTIONS` 기본값은 512MB(Basic)에 맞춰져 있다(`backend/Dockerfile`, 512MB로 제한한 로컬 컨테이너에서 약 400MB). 더 큰 dyno를 쓰거나 더 줄이려면 같은 이름의 Config Var로 덮어쓴다 |
| 레지스트리 푸시가 `unsupported media type` | OCI 인덱스 형식 이미지 | 워크플로는 `--provenance=false --sbom=false`로 빌드한다. 직접 푸시할 때도 같게 |

## 5. 롤백

```bash
heroku releases -a <앱 이름>                 # 이전 릴리스 번호 확인
heroku rollback v<번호> -a <앱 이름>         # 이전 이미지와 설정으로 되돌림
scripts/smoke.sh <프론트> <백엔드>            # 되돌린 뒤 확인
```

- DB 마이그레이션은 되돌리지 않는다. 이전 이미지가 새 스키마에서 동작하지 않으면 롤백 대신 수정 커밋을 `main`에 올린다(마이그레이션은 추가만 하는 규칙이라 대부분 호환된다)
- 프론트는 Vercel 대시보드의 Deployments에서 이전 배포를 Promote to Production 한다
- 자동 배포를 잠시 멈추려면 `gh variable delete HEROKU_APP_NAME`(워크플로가 "배포 건너뜀"으로 끝남). 다시 켜려면 2.4의 명령을 실행한다
