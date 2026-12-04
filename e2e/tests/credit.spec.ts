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
