import { expect, test } from "@playwright/test";

test.describe("스모크: 프론트 → 백엔드 → DB 연결", () => {
  test("[TECH] 첫 화면에서 서버 연결 상태와 데모 모드를 보여 준다", async ({ page }) => {
    await page.goto("/");

    await expect(page.getByRole("heading", { name: "AI 모의면접" })).toBeVisible();
    const status = page.getByLabel("서버 상태");
    await expect(status).toContainText("서버 연결됨");
    await expect(status).toContainText("데모 모드 (가짜 AI)");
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
