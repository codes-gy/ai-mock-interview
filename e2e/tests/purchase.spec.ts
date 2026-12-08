import { type APIResponse, expect, type Page, test } from "@playwright/test";
import { postingPageUrl } from "./posting-page";

/**
 * 모의 결제 충전 (REQ-CRD-02): 이용권을 다 쓴 사용자가 충전한 뒤 다시 면접을 시작한다.
 * 결제 결과는 가짜 결제 대행사 시나리오로 정한다(scripts/e2e.sh가 PAYMENT_FAKE_CONTROL_ENABLED=true로 띄움).
 * 개인정보는 형식만 맞춘 가짜 값이다.
 */
const PASSWORD = "e2e-password-1234";
const PAYMENT_SCENARIO_PATH = "/api/test-support/payment/scenario";
const POSTING =
  "백엔드 개발자를 찾습니다. Kotlin과 Spring Boot로 대규모 트래픽을 처리한 경험이 있는 분, " +
  "장애 대응과 성능 개선 경험, 다른 직군과 협업하며 문제를 해결한 경험을 중요하게 봅니다.";

/** 페이지와 같은 쿠키로 API를 부른다. E2E는 액세스 토큰이 5초라서 401이면 한 번 갱신하고 다시 보낸다 */
async function callApi(page: Page, send: () => Promise<APIResponse>): Promise<APIResponse> {
  const first = await send();
  if (first.status() !== 401) return first;
  expect((await page.request.post("/api/auth/refresh")).status()).toBe(204);
  return send();
}

/** 면접을 시작해 첫 질문에 답한 뒤 포기한다. 답변이 있으므로 이용권은 돌아오지 않는다 (REQ-CRD-04) */
async function useOneCredit(page: Page, jobPostingId: number) {
  const started = await callApi(page, () => page.request.post("/api/interviews", { data: { jobPostingId, questionCount: 3 } }));
  expect(started.status()).toBe(202);
  const id = (await started.json()).id as number;
  let questionId: number | undefined;
  await expect
    .poll(async () => {
      const view = await (await callApi(page, () => page.request.get(`/api/interviews/${id}`))).json();
      questionId = view.currentQuestion?.id;
      return questionId;
    })
    .toBeTruthy();
  const answered = await callApi(page, () =>
    page.request.post(`/api/interviews/${id}/answers`, {
      headers: { "Idempotency-Key": crypto.randomUUID() },
      data: { questionId, text: "캐시를 도입해 응답 시간을 줄였습니다." },
    }),
  );
  expect(answered.status()).toBe(202);
  expect((await callApi(page, () => page.request.post(`/api/interviews/${id}/abandon`))).status()).toBe(200);
}

test.describe("이용권 충전", () => {
  test.afterEach(async ({ request }) => {
    await request.delete(PAYMENT_SCENARIO_PATH);
  });

  test("[REQ-CRD-02][REQ-CRD-03] 이용권을 다 쓴 사용자가 충전하면 다시 면접을 시작할 수 있고 거절된 결제는 충전되지 않는다", async ({
    page,
    request,
  }) => {
    test.setTimeout(60_000);
    await page.goto("/signup");
    await page.getByLabel("이메일").fill(`e2e+purchase-${crypto.randomUUID()}@example.test`);
    await page.getByLabel("비밀번호").fill(PASSWORD);
    await page.getByRole("button", { name: "가입하기", exact: true }).click();
    await expect(page).toHaveURL(/\/dashboard$/);
    await page.goto("/job-postings/new");
    await page.getByLabel("공고 주소").fill(await postingPageUrl(POSTING));
    await page.getByRole("button", { name: "공고 읽고 역량 분석" }).click();
    await expect(page.getByRole("list", { name: "요구 역량" })).toBeVisible();
    const jobPostingId = Number(new URL(page.url()).pathname.split("/").pop());

    // 가입 지급 3개를 모두 쓴다
    for (let i = 0; i < 3; i++) await useOneCredit(page, jobPostingId);

    // 이용권이 없으면 면접을 시작할 수 없고 이용권 화면으로 안내한다
    await page.goto("/interviews/new");
    await page.getByRole("button", { name: "면접 시작" }).click();
    // Next.js 경로 알림도 role=alert이므로 화면 영역 안에서 찾는다 (개발 기록 사례 6)
    const noCredit = page.getByRole("main").getByRole("alert");
    await expect(noCredit).toBeVisible();
    await noCredit.getByRole("link", { name: "이용권 보기" }).click();
    await expect(page).toHaveURL(/\/credits$/);
    await expect(page.getByLabel("이용권 잔액")).toContainText("0개");

    // 거절된 결제는 충전되지 않는다
    expect((await request.put(PAYMENT_SCENARIO_PATH, { data: { scenario: "decline", times: 1 } })).ok()).toBe(true);
    const purchase = page.getByRole("region", { name: "이용권 충전" });
    await purchase.getByRole("radio", { name: "10개" }).check();
    await purchase.getByRole("button", { name: "충전하기" }).click();
    await expect(purchase.getByRole("alert")).toContainText("결제가 거절되었습니다");
    await expect(page.getByLabel("이용권 잔액")).toContainText("0개");

    // 다시 충전하면 승인된다
    await purchase.getByRole("radio", { name: "5개" }).check();
    await purchase.getByRole("button", { name: "충전하기" }).click();
    await expect(purchase.getByText("이용권 5개를 충전했습니다.")).toBeVisible();
    await expect(page.getByLabel("이용권 잔액")).toContainText("5개");
    const rows = page.getByRole("table", { name: "이용권 내역" }).getByRole("row");
    // 방금 충전한 내역이 맨 위(머리글 다음)에 온다
    await expect(rows.nth(1)).toContainText("충전");
    await expect(rows.nth(1)).toContainText("+5");

    // 충전한 이용권으로 면접을 시작한다
    await page.goto("/interviews/new");
    await page.getByRole("button", { name: "면접 시작" }).click();
    await expect(page).toHaveURL(/\/interviews\/\d+$/);
    const me = await callApi(page, () => page.request.get("/api/me"));
    expect((await me.json()).creditBalance).toBe(4);
  });
});
