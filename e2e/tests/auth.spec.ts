import { expect, type Page, test } from "@playwright/test";

/**
 * S1 앞부분: 가입, 로그인, 데모 로그인. scripts/e2e.sh가 액세스 토큰 만료를 짧게(기본 5초) 설정한다.
 * 개인정보는 형식만 맞춘 가짜 값이다.
 */
const PASSWORD = "e2e-password-1234";
const ACCESS_TOKEN_TTL_MS = Number(process.env.E2E_ACCESS_TOKEN_TTL_MS ?? 5_000);

/** 테스트마다 고유한 사용자 (docs/03-testing.md 5장) */
function uniqueEmail(prefix: string) {
  return `e2e+${prefix}-${crypto.randomUUID()}@example.test`;
}
/** scripts/e2e.sh의 ADMIN_EMAILS와 같아야 한다. 운영자 판정이 이메일 목록 기준이라 고정 계정을 쓴다 */
const ADMIN_EMAIL = "e2e-admin@example.test";

async function submitAuthForm(page: Page, email: string, password: string, button: string) {
  await page.getByLabel("이메일").fill(email);
  await page.getByLabel("비밀번호").fill(password);
  await page.getByRole("button", { name: button, exact: true }).click();
}

test.describe("인증", () => {
  test("[REQ-AUTH-01] [REQ-AUTH-02] 가입하면 대시보드로 가고, 로그아웃 후 같은 계정으로 다시 로그인한다", async ({ page }) => {
    const email = uniqueEmail("signup");

    await page.goto("/signup");
    await submitAuthForm(page, email, PASSWORD, "가입하기");
    await expect(page).toHaveURL(/\/dashboard$/);
    await expect(page.getByLabel("내 정보")).toContainText(email);

    await page.getByRole("button", { name: "로그아웃" }).click();
    await expect(page).toHaveURL(/\/login$/);
    // 로그아웃 후에는 보호된 화면에 들어갈 수 없다
    await page.goto("/dashboard");
    await expect(page).toHaveURL(/\/login$/);

    await submitAuthForm(page, email, PASSWORD, "로그인");
    await expect(page).toHaveURL(/\/dashboard$/);
    await expect(page.getByLabel("내 정보")).toContainText(email);
  });

  test("[REQ-AUTH-01] 이미 가입된 이메일로 가입하면 안내 메시지를 보여 준다", async ({ page, request }) => {
    const email = uniqueEmail("dup");
    expect((await request.post("/api/auth/signup", { data: { email, password: PASSWORD } })).status()).toBe(201);

    await page.goto("/signup");
    await submitAuthForm(page, email, PASSWORD, "가입하기");

    // Next.js의 경로 알림(route announcer)도 role=alert이므로 폼 안에서 찾는다
    await expect(page.getByRole("form", { name: "가입" }).getByRole("alert")).toHaveText("이미 가입된 이메일입니다.");
    await expect(page).toHaveURL(/\/signup$/);
  });

  test("[REQ-AUTH-02] 틀린 비밀번호로는 로그인할 수 없고 계정 존재 여부를 드러내지 않는다", async ({ page, request }) => {
    const email = uniqueEmail("wrong");
    await request.post("/api/auth/signup", { data: { email, password: PASSWORD } });

    await page.goto("/login");
    await submitAuthForm(page, email, "not-the-password", "로그인");

    await expect(page.getByRole("form", { name: "로그인" }).getByRole("alert")).toHaveText(
      "이메일 또는 비밀번호가 올바르지 않습니다.",
    );
    await expect(page).toHaveURL(/\/login$/);
  });

  test("[REQ-AUTH-02] 로그인하지 않고 대시보드에 오면 로그인 화면으로 보낸다", async ({ page }) => {
    await page.goto("/dashboard");
    await expect(page).toHaveURL(/\/login$/);
  });

  test("[REQ-AUTH-02] 액세스 토큰이 만료돼도 리프레시 토큰으로 자동 갱신되어 로그인이 유지된다", async ({ page }) => {
    const email = uniqueEmail("refresh");
    await page.goto("/signup");
    await submitAuthForm(page, email, PASSWORD, "가입하기");
    await expect(page.getByLabel("내 정보")).toContainText(email);

    await page.waitForTimeout(ACCESS_TOKEN_TTL_MS + 1_000); // 액세스 토큰(쿠키) 만료를 기다린다
    const refreshed = page.waitForResponse((r) => r.url().endsWith("/api/auth/refresh"));
    await page.reload();

    expect((await refreshed).status()).toBe(204);
    await expect(page).toHaveURL(/\/dashboard$/);
    await expect(page.getByLabel("내 정보")).toContainText(email);
  });

  test("[REQ-AUTH-02] 두 탭이 동시에 리프레시 토큰을 갱신해도 둘 다 로그인이 유지된다", async ({ page, context }) => {
    const email = uniqueEmail("two-tabs");
    await page.goto("/signup");
    await submitAuthForm(page, email, PASSWORD, "가입하기");
    await expect(page.getByLabel("내 정보")).toContainText(email);
    const other = await context.newPage(); // 같은 쿠키를 쓰는 두 번째 탭
    await other.goto("/dashboard");
    await expect(other.getByLabel("내 정보")).toContainText(email);

    await page.waitForTimeout(ACCESS_TOKEN_TTL_MS + 1_000); // 액세스 토큰(쿠키) 만료를 기다린다
    const refreshes: number[] = [];
    for (const tab of [page, other]) {
      tab.on("response", (r) => {
        if (r.url().endsWith("/api/auth/refresh")) refreshes.push(r.status());
      });
    }
    await Promise.all([page.reload(), other.reload()]);

    for (const tab of [page, other]) {
      await expect(tab).toHaveURL(/\/dashboard$/);
      await expect(tab.getByLabel("내 정보")).toContainText(email);
    }
    expect(refreshes.length).toBeGreaterThanOrEqual(1);
    expect(refreshes.every((status) => status === 204)).toBe(true);

    // 갱신 뒤에도 두 탭 모두 다시 불러올 수 있다 (계열이 폐기되지 않았다)
    await page.reload();
    await expect(page.getByLabel("내 정보")).toContainText(email);
  });

  test("[REQ-AUTH-06] 5번 틀리면 막고 이유를 보여 주며, 다른 IP에서는 로그인된다", async ({ page, playwright, baseURL }) => {
    const email = uniqueEmail("throttle");
    // 로컬에는 Vercel이 없으므로 접속자 IP를 머리말로 정한다. Next.js(proxy.ts)를 거쳐 백엔드까지 가는지 함께 확인한다
    const from = (ip: string) => playwright.request.newContext({ baseURL, extraHTTPHeaders: { "x-forwarded-for": ip } });
    const [first, second] = await Promise.all([from("203.0.113.10"), from("203.0.113.20")]);
    const login = (client: typeof first, password: string) => client.post("/api/auth/login", { data: { email, password } }).then((r) => r.status());
    expect((await first.post("/api/auth/signup", { data: { email, password: PASSWORD } })).status()).toBe(201);

    for (let i = 0; i < 5; i++) expect(await login(first, "wrong-password")).toBe(401);
    expect(await login(first, PASSWORD)).toBe(429);
    expect(await login(second, PASSWORD)).toBe(200);

    await page.setExtraHTTPHeaders({ "x-forwarded-for": "203.0.113.10" });
    await page.goto("/login");
    await page.getByLabel("이메일").fill(email);
    await page.getByLabel("비밀번호").fill(PASSWORD);
    await page.getByRole("button", { name: "로그인", exact: true }).click();
    await expect(page.getByText(/로그인 시도가 너무 많습니다. \d+분 뒤에/)).toBeVisible();
    await Promise.all([first.dispose(), second.dispose()]);
  });

  test("[REQ-AUTH-05] 데모 계정 버튼 한 번으로 로그인하고 데모 계정임을 표시한다", async ({ page }) => {
    await page.goto("/login");
    await page.getByRole("button", { name: "데모 계정으로 바로 시작" }).click();

    await expect(page).toHaveURL(/\/dashboard$/);
    await expect(page.getByLabel("내 정보")).toContainText("데모 계정입니다");
  });

  test("[REQ-AUTH-04] 일반 사용자는 운영자 API에서 403, ADMIN_EMAILS의 사용자는 200", async ({ playwright, baseURL }) => {
    const user = await playwright.request.newContext({ baseURL });
    await user.post("/api/auth/signup", { data: { email: uniqueEmail("plain"), password: PASSWORD } });
    const forbidden = await user.get("/api/admin/ping");
    expect(forbidden.status()).toBe(403);
    expect((await forbidden.json()).code).toBe("FORBIDDEN");

    const admin = await playwright.request.newContext({ baseURL });
    const signup = await admin.post("/api/auth/signup", { data: { email: ADMIN_EMAIL, password: PASSWORD } });
    if (signup.status() === 409) {
      await admin.post("/api/auth/login", { data: { email: ADMIN_EMAIL, password: PASSWORD } });
    }
    expect((await admin.get("/api/admin/ping")).status()).toBe(200);

    await user.dispose();
    await admin.dispose();
  });

  test("[TECH] 다른 출처에서 보낸 상태 변경 요청은 프록시를 거쳐도 403이다 (ADR-003)", async ({ request }) => {
    const response = await request.post("/api/auth/demo", { headers: { Origin: "https://evil.example.com" } });

    expect(response.status()).toBe(403);
    expect((await response.json()).code).toBe("FORBIDDEN");
  });
});
