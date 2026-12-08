import { expect, test } from "@playwright/test";

test.describe("스모크: 프론트, 백엔드, DB 연결", () => {
  test("[TECH] 첫 화면에서 서버 연결 상태와 데모 모드를 보여 준다", async ({ page }) => {
    await page.goto("/");

    await expect(page.getByRole("heading", { name: "AI 모의면접" })).toBeVisible();
    const status = page.getByLabel("서버 상태");
    await expect(status).toContainText("서버 연결됨");
    await expect(status).toContainText("데모 모드 (가짜 AI)");
  });

  test("[TECH] 다크 모드로 바꾸면 새로고침해도 첫 화면부터 다크로 그리고, 운영체제 설정보다 우선한다", async ({ page }) => {
    await page.emulateMedia({ colorScheme: "light" });
    await page.goto("/");
    const html = page.locator("html");
    await expect(html).not.toHaveAttribute("data-theme", /./);

    await page.getByRole("button", { name: "다크 모드로 전환" }).click();
    await expect(html).toHaveAttribute("data-theme", "dark");
    const darkPage = await page.evaluate(() => getComputedStyle(document.body).backgroundColor);

    // 새로고침하면 head의 스크립트가 그리기 전에 다크를 붙인다. 버튼보다 먼저 바탕색이 다크인지 본다
    await page.reload({ waitUntil: "commit" });
    await expect(html).toHaveAttribute("data-theme", "dark");
    await expect.poll(() => page.evaluate(() => getComputedStyle(document.body).backgroundColor)).toBe(darkPage);

    await page.getByRole("button", { name: "라이트 모드로 전환" }).click();
    await expect(html).toHaveAttribute("data-theme", "light");
  });

  test("[TECH] Next.js 프록시를 거친 헬스 체크가 DB 연결까지 UP이다", async ({ request }) => {
    const response = await request.get("/api/health");

    expect(response.status()).toBe(200);
    const body = await response.json();
    expect(body.status).toBe("UP");
    expect(body.components.db.status).toBe("UP");
  });

  test("[TECH] 로그인이 필요한 API는 프록시를 거쳐도 401 Problem Details를 돌려준다", async ({ request }) => {
    const response = await request.get("/api/interviews");

    expect(response.status()).toBe(401);
    expect(response.headers()["content-type"]).toContain("application/problem+json");
    expect((await response.json()).code).toBe("UNAUTHENTICATED");
  });
});
