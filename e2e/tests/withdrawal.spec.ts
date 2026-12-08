import path from "node:path";
import { expect, test } from "@playwright/test";

/**
 * 회원 탈퇴 (REQ-RET-02): 가입하고 이력서를 올린 뒤 설정에서 탈퇴하면 같은 계정으로 다시 로그인할 수 없다.
 * 개인정보는 형식만 맞춘 가짜 값이다.
 */
const PASSWORD = "e2e-password-1234";

test("[REQ-RET-02] 가입하고 이력서를 올린 뒤 탈퇴하면 로그인할 수 없고 API도 쓸 수 없다", async ({ page }) => {
  const email = `e2e+withdraw-${crypto.randomUUID()}@example.test`;
  await page.goto("/signup");
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(PASSWORD);
  await page.getByRole("button", { name: "가입하기", exact: true }).click();
  await expect(page).toHaveURL(/\/dashboard$/);

  await page.goto("/resumes/new");
  // 이력서는 PDF로만 올린다(ADR-016). 연락처가 든 한글 예시 PDF(가상 인물, scripts/fixtures/make_resume_pdfs.py)
  await page.getByLabel("이력서 PDF").setInputFiles(path.join(__dirname, "..", "fixtures", "resume-with-contact.pdf"));
  await page.getByRole("button", { name: "등록하고 경험 추출" }).click();
  await expect(page).toHaveURL(/\/resumes\/\d+$/);

  await page.goto("/settings");
  await page.getByRole("button", { name: "회원 탈퇴" }).click();
  await page.getByRole("dialog", { name: "정말 탈퇴할까요?" }).getByRole("button", { name: "탈퇴하기" }).click();
  await expect(page).toHaveURL(/\/login$/);

  // 같은 계정으로 다시 로그인할 수 없다
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(PASSWORD);
  await page.getByRole("button", { name: "로그인", exact: true }).click();
  await expect(page.getByRole("main").getByRole("alert")).toContainText("이메일 또는 비밀번호가 올바르지 않습니다");
  expect((await page.request.get("/api/me")).status()).toBe(401);
  expect((await page.request.get("/api/resumes")).status()).toBe(401);
});

test("[REQ-RET-02] 데모 계정은 설정에서 탈퇴 버튼 대신 안내를 본다", async ({ page }) => {
  await page.goto("/login");
  await page.getByRole("button", { name: "데모 계정으로 바로 시작" }).click();
  await expect(page).toHaveURL(/\/dashboard$/);

  await page.getByRole("link", { name: "설정" }).click();
  await expect(page.getByText("데모 계정은 여러 사람이 함께 쓰는 공용 계정이라 탈퇴할 수 없습니다.")).toBeVisible();
  await expect(page.getByRole("button", { name: "회원 탈퇴" })).toHaveCount(0);
});
