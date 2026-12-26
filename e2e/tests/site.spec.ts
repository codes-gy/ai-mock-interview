import { expect, test } from "@playwright/test";

test.describe("첫인상과 보안 헤더", () => {
  test("[TECH] 화면 응답에 보안 헤더가 있고 X-Powered-By는 없다", async ({ request }) => {
    const headers = (await request.get("/")).headers();
    expect(headers["x-content-type-options"]).toBe("nosniff");
    expect(headers["content-security-policy"]).toContain("frame-ancestors 'none'");
    expect(headers["x-powered-by"]).toBeUndefined();
  });

  test("[TECH] 공유 이미지, robots.txt, sitemap.xml을 읽을 수 있다", async ({ page, request }) => {
    await page.goto("/");
    const image = await page.locator('meta[property="og:image"]').getAttribute("content");
    // 태그의 주소는 운영 도메인 기준이므로 경로만 지금 서버로 요청한다
    const { pathname, search } = new URL(image!);
    const response = await request.get(pathname + search);
    expect(response.status()).toBe(200);
    expect(response.headers()["content-type"]).toBe("image/png");
    expect(await (await request.get("/robots.txt")).text()).toContain("Sitemap: ");
    expect(await (await request.get("/sitemap.xml")).text()).toContain("/signup</loc>");
  });

  test("[TECH] 없는 주소는 404와 한국어 안내를 준다", async ({ page }) => {
    const response = await page.goto("/no-such-page");
    expect(response!.status()).toBe(404);
    await expect(page.getByRole("heading", { name: "페이지를 찾을 수 없습니다" })).toBeVisible();
  });

  test("[TECH] 휴대폰 랜딩의 배지는 글자 너비만큼만 보인다", async ({ page }) => {
    await page.setViewportSize({ width: 390, height: 844 });
    await page.goto("/");
    for (const badge of [page.getByText("AI 면접관이 공고를 읽고 질문합니다"), page.getByText("꼬리 질문", { exact: true }).first()]) {
      expect((await badge.boundingBox())!.width).toBeLessThan(300);
    }
  });
});
