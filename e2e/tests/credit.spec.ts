import { expect, test } from "@playwright/test";

/**
 * 이용권: 가입 지급과 내역 화면. 개인정보는 형식만 맞춘 가짜 값이다.
 * S2(면접 실패 시 환불)는 면접 시작과 실패 흐름이 생기는 면접 Issue(#9)에서 이어서 검증한다.
 */
const PASSWORD = "e2e-password-1234";

test("[REQ-AUTH-01] [REQ-CRD-05] 가입하면 이용권 3개를 받고 이용권 화면에서 가입 지급 내역을 본다", async ({ page }) => {
  const email = `e2e+credit-${crypto.randomUUID()}@example.test`;

  await page.goto("/signup");
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(PASSWORD);
  await page.getByRole("button", { name: "가입하기", exact: true }).click();
  await expect(page).toHaveURL(/\/dashboard$/);

  await page.getByRole("link", { name: "이용권 3개" }).click();
  await expect(page).toHaveURL(/\/credits$/);
  await expect(page.getByLabel("이용권 잔액")).toContainText("3개");
  const rows = page.getByRole("table", { name: "이용권 내역" }).getByRole("row");
  await expect(rows).toHaveCount(2); // 머리글 + 가입 지급
  await expect(rows.nth(1)).toContainText("가입 지급");
  await expect(rows.nth(1)).toContainText("+3");
});

test("[REQ-CRD-05] 로그인하지 않고 이용권 화면에 오면 로그인 화면으로 보낸다", async ({ page }) => {
  await page.goto("/credits");
  await expect(page).toHaveURL(/\/login$/);
});

test("[REQ-CRD-06][REQ-CRD-07] 운영자가 부여하면 사용자 잔액이 늘고, 회수하면 줄어들며 내역에 운영자 지급과 회수가 보인다", async ({ page, browser }) => {
  const email = `e2e+admin-credit-${crypto.randomUUID()}@example.test`;
  await page.goto("/signup");
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(PASSWORD);
  await page.getByRole("button", { name: "가입하기", exact: true }).click();
  await expect(page).toHaveURL(/\/dashboard$/);

  // 운영자: scripts/e2e.sh의 ADMIN_EMAILS 계정 (다른 E2E와 같은 고정 계정)
  const admin = await browser.newContext();
  const adminPage = await admin.newPage();
  const signup = await adminPage.request.post("/api/auth/signup", { data: { email: "e2e-admin@example.test", password: PASSWORD } });
  if (signup.status() === 409) {
    expect((await adminPage.request.post("/api/auth/login", { data: { email: "e2e-admin@example.test", password: PASSWORD } })).ok()).toBe(true);
  }
  await adminPage.goto("/admin");
  const panel = adminPage.getByRole("region", { name: "이용권 관리" });
  await panel.getByLabel("사용자 이메일").fill(email);
  await panel.getByRole("button", { name: "찾기" }).click();
  await expect(panel.getByRole("region", { name: "찾은 사용자" })).toContainText("현재 잔액 3개");

  await panel.getByLabel("수량", { exact: true }).fill("5");
  await panel.getByLabel("사유", { exact: true }).fill("이벤트 보상");
  await panel.getByRole("button", { name: "부여하기" }).click();
  await expect(panel.getByRole("status")).toContainText("현재 잔액 8개");

  await page.goto("/credits");
  await expect(page.getByLabel("이용권 잔액")).toContainText("8개");
  const rows = page.getByRole("table", { name: "이용권 내역" }).getByRole("row");
  // 최신 내역이 맨 위(머리글 다음)에 온다
  await expect(rows.nth(1)).toContainText("운영자 지급");
  await expect(rows.nth(1)).toContainText("이벤트 보상");
  await expect(rows.nth(1)).toContainText("+5");

  await panel.getByLabel("처리", { exact: true }).selectOption("REVOKE");
  await panel.getByLabel("수량", { exact: true }).fill("2");
  await panel.getByLabel("사유", { exact: true }).fill("잘못 지급");
  await panel.getByRole("button", { name: "회수하기" }).click();
  await expect(panel.getByRole("status")).toContainText("현재 잔액 6개");
  // 잔액보다 많이 회수하면 거부되고 잔액은 그대로다
  await panel.getByLabel("수량", { exact: true }).fill("7");
  await panel.getByLabel("사유", { exact: true }).fill("확인");
  await panel.getByRole("button", { name: "회수하기" }).click();
  await expect(panel.getByRole("alert")).toContainText("잔액(6개)보다 많이 회수할 수 없습니다");
  await admin.close();

  await page.reload();
  await expect(page.getByLabel("이용권 잔액")).toContainText("6개");
  // 회수가 가장 최신이라 맨 위, 그 아래에 앞서 받은 운영자 지급
  await expect(rows.nth(1)).toContainText("운영자 회수");
  await expect(rows.nth(1)).toContainText("-2");
  await expect(rows.nth(2)).toContainText("운영자 지급");
});
