import { expect, test } from "@playwright/test";
import { postingPageUrl } from "./posting-page";

/**
 * 알림과 면접 결과 화면 (REQ-NTF-01, 02, 03, REQ-GRW-03). 가짜 AI로 공고 분석이 끝나면 알림이 오고,
 * 면접을 시작하면 결과 화면에 나온다. 개인정보는 형식만 맞춘 가짜 값이다.
 */
const PASSWORD = "e2e-password-1234";
const POSTING =
  "백엔드 개발자를 찾습니다. Kotlin과 Spring Boot로 대규모 트래픽을 처리한 경험이 있는 분, " +
  "장애 대응과 성능 개선 경험, 다른 직군과 협업하며 문제를 해결한 경험을 중요하게 봅니다.";

test("[REQ-NTF-01][REQ-NTF-02][REQ-NTF-03][REQ-GRW-03] 공고 분석이 끝나면 알림이 뜨고, 알림을 누르면 공고로 가며, 본 면접은 결과 화면에 모인다", async ({ page }) => {
  await page.goto("/signup");
  await page.getByLabel("이메일").fill(`e2e+notify-${crypto.randomUUID()}@example.test`);
  await page.getByLabel("비밀번호").fill(PASSWORD);
  await page.getByRole("button", { name: "가입하기", exact: true }).click();
  await expect(page).toHaveURL(/\/dashboard$/);
  await expect(page.getByRole("button", { name: "알림" })).toBeVisible();

  // 공고를 등록하면 분석이 끝난 뒤 화면 구석에 알림이 잠깐 뜨고 종에 안 읽은 수가 생긴다
  await page.goto("/job-postings/new");
  await page.getByLabel("공고 주소").fill(await postingPageUrl(POSTING));
  await page.getByRole("button", { name: "공고 읽고 역량 분석" }).click();
  await expect(page).toHaveURL(/\/job-postings\/\d+$/);
  const postingUrl = page.url();
  await expect(page.getByRole("status", { name: "새 알림" })).toContainText("공고 역량 분석이 끝났습니다");
  const bell = page.getByRole("button", { name: "알림, 안 읽은 알림 1개" });
  await expect(bell).toBeVisible();

  // 알림을 누르면 읽음이 되고 공고 화면으로 간다
  await page.goto("/dashboard");
  await page.getByRole("button", { name: "알림, 안 읽은 알림 1개" }).click();
  await page.getByRole("list", { name: "알림 목록" }).getByRole("link", { name: /공고 역량 분석이 끝났습니다/ }).click();
  await expect(page).toHaveURL(postingUrl);
  await expect(page.getByRole("button", { name: "알림" })).toBeVisible();

  // 면접을 시작하면 결과 화면에 진행 중으로 나오고 이어서 답할 수 있다
  await page.goto("/interviews/new");
  await page.getByRole("button", { name: "면접 시작" }).click();
  await expect(page).toHaveURL(/\/interviews\/\d+$/);
  const interviewPath = new URL(page.url()).pathname;
  await page.getByRole("link", { name: "면접 결과" }).click();
  const rows = page.getByRole("list", { name: "면접 결과 목록" }).getByRole("listitem");
  await expect(rows).toHaveCount(1);
  await expect(rows.first()).toContainText("진행 중");
  await expect(rows.first().getByRole("link", { name: /이어서 답하기/ })).toHaveAttribute("href", interviewPath);
  await expect(page.getByRole("region", { name: "결과 요약" })).toContainText("1회");
});
