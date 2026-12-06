// 면접 시작 몰림 부하 테스트 (Issue #23, docs/03-testing.md 3장, 11장). 실행: scripts/load.sh
//
// 1. 가상 사용자(VU)마다 테스트 사용자를 새로 만들고(가입 지급 이용권 3개) 공고를 등록해 분석이 끝나기를 기다린다
// 2. 모든 VU가 같은 시각(START_AT)에 면접 시작을 PARALLEL번씩 동시에 보낸다 (사용자 사이, 같은 사용자 안 모두 몰림)
// 3. 사용자마다 확인한다
//    - 202는 정확히 1번이고 나머지는 409(이미 진행 중) (REQ-ITV-01, REQ-CRD-03 동시 시작)
//    - 잔액은 음수가 아니고 원장 합계와 같다 (ADR-006 불변식)
//    - 원장의 사용(USE) 건수가 202 응답 수와 같다
// 4. 면접 시작 응답 시간 p95를 잰다 (임계값 P95_MS, 기본 1000ms)
//
// 환경변수: BASE_URL(기본 http://localhost:8080), VUS(기본 20), PARALLEL(기본 5), P95_MS(기본 1000)
// 개인정보는 쓰지 않는다. 이메일은 형식만 맞춘 가짜 값(load+<uuid>@example.test)이다.
import http from "k6/http";
import { check, fail, sleep } from "k6";
import { Counter, Trend } from "k6/metrics";

const BASE_URL = (__ENV.BASE_URL || "http://localhost:8080").replace(/\/$/, "");
const VUS = Number(__ENV.VUS || 20);
const PARALLEL = Number(__ENV.PARALLEL || 5);
const P95_MS = Number(__ENV.P95_MS || 1000);
const PREPARE_SECONDS = Number(__ENV.PREPARE_SECONDS || 60);

const startDuration = new Trend("interview_start_duration", true);
const accepted = new Counter("interview_start_accepted");
const conflicts = new Counter("interview_start_conflict");
const unexpected = new Counter("interview_start_unexpected");
const invariantViolations = new Counter("credit_invariant_violations");

export const options = {
  scenarios: {
    rush: { executor: "per-vu-iterations", vus: VUS, iterations: 1, maxDuration: `${PREPARE_SECONDS + 120}s` },
  },
  thresholds: {
    interview_start_duration: [`p(95)<${P95_MS}`],
    credit_invariant_violations: ["count==0"],
    interview_start_unexpected: ["count==0"],
    checks: ["rate==1"],
  },
};

const JSON_HEADERS = { "Content-Type": "application/json" };
const POSTING =
  "백엔드 개발자를 찾습니다. Kotlin과 Spring Boot로 대규모 트래픽을 처리한 경험, " +
  "장애 대응과 성능 개선 경험, 다른 직군과 협업하며 문제를 해결한 경험을 중요하게 봅니다.";

/** 모든 VU가 준비를 마친 뒤 같은 순간에 시작하도록 공통 시각을 정한다 */
export function setup() {
  const health = http.get(`${BASE_URL}/api/health`);
  if (health.status !== 200) fail(`서버가 준비되지 않았습니다: ${BASE_URL} (${health.status})`);
  return { startAt: Date.now() + PREPARE_SECONDS * 1000 };
}

function uuid() {
  return "xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx".replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === "x" ? r : (r & 0x3) | 0x8).toString(16);
  });
}

function prepare() {
  const email = `load+${uuid()}@example.test`;
  const signup = http.post(`${BASE_URL}/api/auth/signup`, JSON.stringify({ email, password: "load-password-1234" }), {
    headers: JSON_HEADERS,
  });
  if (!check(signup, { "가입 201": (r) => r.status === 201 })) fail(`가입 실패 ${signup.status}`);

  // 공고는 주소로 등록한다(ADR-017). 부하 측정은 면접 시작이 대상이라 외부 페이지를 읽지 않도록 본문을 함께 보낸다(읽기 실패 후 붙여 넣기 경로)
  const posting = http.post(`${BASE_URL}/api/job-postings`, JSON.stringify({ url: "https://jobs.example.com/postings/load", rawText: POSTING }), { headers: JSON_HEADERS });
  if (!check(posting, { "공고 등록 202": (r) => r.status === 202 })) fail(`공고 등록 실패 ${posting.status}`);
  const postingId = posting.json("id");

  for (let i = 0; i < 60; i++) {
    const status = http.get(`${BASE_URL}/api/job-postings/${postingId}`).json("analysisStatus");
    if (status === "DONE") return postingId;
    if (status === "FAILED") fail("공고 분석 실패");
    sleep(0.5);
  }
  fail("공고 분석이 30초 안에 끝나지 않았습니다");
}

/** scripts/e2e.sh는 액세스 토큰 만료를 5초로 짧게 두므로, 기다린 뒤에는 브라우저처럼 리프레시 토큰으로 갱신한다 */
function refreshSession() {
  const r = http.post(`${BASE_URL}/api/auth/refresh`);
  if (!check(r, { "세션 갱신 204": (res) => res.status === 204 })) fail(`세션 갱신 실패 ${r.status}`);
}

export default function (data) {
  const postingId = prepare();

  const wait = (data.startAt - Date.now()) / 1000;
  if (wait < 0) fail(`준비가 늦었습니다. PREPARE_SECONDS(${PREPARE_SECONDS})를 늘리세요`);
  sleep(wait);
  refreshSession();

  const body = JSON.stringify({ jobPostingId: postingId, questionCount: 3 });
  const requests = Array.from({ length: PARALLEL }, () => ["POST", `${BASE_URL}/api/interviews`, body, { headers: JSON_HEADERS }]);
  const responses = http.batch(requests);

  let ok = 0;
  for (const r of responses) {
    startDuration.add(r.timings.duration);
    if (r.status === 202) {
      ok++;
      accepted.add(1);
    } else if (r.status === 409) {
      conflicts.add(1);
    } else {
      unexpected.add(1);
      console.error(`예상하지 못한 응답 ${r.status}: ${r.body}`);
    }
  }
  check(ok, { "사용자마다 면접 시작은 정확히 1건 성공": (n) => n === 1 });

  // 질문 세트 생성(비동기)이 실패하면 환불이 생길 수 있으므로 잠시 기다린 뒤 원장을 본다
  sleep(2);
  refreshSession();
  const ledger = http.get(`${BASE_URL}/api/credits/ledger`);
  check(ledger, { "원장 조회 200": (r) => r.status === 200 });
  const balance = ledger.json("balance");
  const entries = ledger.json("entries") || [];
  const sum = entries.reduce((acc, e) => acc + e.amount, 0);
  const uses = entries.filter((e) => e.type === "USE").length;
  const consistent = balance >= 0 && balance === sum && uses === ok;
  if (!consistent) {
    invariantViolations.add(1);
    console.error(`이용권 불일치: 잔액 ${balance}, 원장 합계 ${sum}, 사용 ${uses}, 시작 성공 ${ok}`);
  }
  check(consistent, { "잔액은 음수가 아니고 원장 합계와 같으며 사용 건수가 시작 성공 수와 같다": (v) => v });
}
