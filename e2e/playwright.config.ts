import { defineConfig, devices } from "@playwright/test";

/**
 * E2E는 실제 Next.js + Spring + PostgreSQL을 띄운 상태에서 실행한다 (scripts/e2e.sh).
 * LLM은 가짜 구현(LLM_PROVIDER=fake)을 쓴다.
 */
export default defineConfig({
  testDir: "./tests",
  timeout: 30_000,
  expect: { timeout: 10_000 },
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0, // 불안정한 테스트를 재시도로 숨기지 않는다 (docs/04-agent-workflow.md 4절)
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : [["list"]],
  use: {
    baseURL: process.env.E2E_BASE_URL ?? "http://localhost:3000",
    trace: "retain-on-failure",
    screenshot: "only-on-failure",
    locale: "ko-KR",
  },
  // 가짜 LLM 시나리오는 백엔드 전체에 걸린다. 작업 폴더끼리는 scripts/e2e.sh가 백엔드를 따로 띄워 나뉘지만,
  // 한 번의 실행 안에서 시나리오를 바꾸는 파일끼리 동시에 돌면 서로의 LLM 호출이 시나리오를 소비한다.
  // 그래서 면접 시나리오(interview.spec.ts)는 같은 실행의 다른 테스트가 모두 끝난 뒤에 따로 돈다
  // 충전(purchase.spec.ts), 이력서(resumes.spec.ts), 탈퇴(withdrawal.spec.ts, 이력서 업로드가 LLM을 부름), 음성 면접(voice.spec.ts, 질문 생성), 알림(notifications.spec.ts, 공고 분석과 질문 생성)도 가짜 LLM을 부르므로 같은 이유로 면접 시나리오 다음에 따로 돈다
  projects: [
    { name: "chromium", use: { ...devices["Desktop Chrome"] }, testIgnore: /(interview|purchase|resumes|withdrawal|voice|notifications)\.spec\.ts/ },
    { name: "chromium-interview", use: { ...devices["Desktop Chrome"] }, testMatch: /interview\.spec\.ts/, dependencies: ["chromium"] },
    { name: "chromium-purchase", use: { ...devices["Desktop Chrome"] }, testMatch: /(purchase|resumes|withdrawal|voice|notifications)\.spec\.ts/, dependencies: ["chromium-interview"] },
  ],
});
