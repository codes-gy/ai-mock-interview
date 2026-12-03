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
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
});
