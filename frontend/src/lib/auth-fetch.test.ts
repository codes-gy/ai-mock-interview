import { delay, http, HttpResponse } from "msw";
import { describe, expect, it } from "vitest";
import { api } from "@/lib/api/client";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";

/** 액세스 토큰이 만료된 서버: refresh가 성공하기 전까지 /api/me는 401 */
function expiredSession(options: { refreshOk?: boolean; refreshDelayMs?: number } = {}) {
  const calls = { refresh: 0, me: 0 };
  let renewed = false;
  server.use(
    http.get("*/api/me", () => {
      calls.me += 1;
      return renewed ? HttpResponse.json(TEST_ME) : problem(401, "UNAUTHENTICATED");
    }),
    http.post("*/api/auth/refresh", async () => {
      calls.refresh += 1;
      await delay(options.refreshDelayMs ?? 0);
      if (options.refreshOk === false) return problem(401, "UNAUTHENTICATED");
      renewed = true;
      return new HttpResponse(null, { status: 204 });
    }),
  );
  return calls;
}

describe("401 → 토큰 갱신 → 재시도", () => {
  it("[REQ-AUTH-02] 401을 받으면 토큰을 갱신하고 원래 요청을 다시 보내 성공한다", async () => {
    const calls = expiredSession();

    const { data, response } = await api.GET("/api/me");

    expect(response.status).toBe(200);
    expect(data).toEqual(TEST_ME);
    expect(calls).toEqual({ refresh: 1, me: 2 });
  });

  it("[REQ-AUTH-02] 동시에 여러 요청이 401을 받아도 갱신은 한 번만 한다", async () => {
    const calls = expiredSession({ refreshDelayMs: 30 });

    const results = await Promise.all([api.GET("/api/me"), api.GET("/api/me"), api.GET("/api/me")]);

    expect(results.map((r) => r.response.status)).toEqual([200, 200, 200]);
    expect(calls.refresh).toBe(1);
  });

  it("[REQ-AUTH-02] 갱신이 실패하면 다시 시도하지 않고 원래 401을 돌려준다", async () => {
    const calls = expiredSession({ refreshOk: false });

    const { error, response } = await api.GET("/api/me");

    expect(response.status).toBe(401);
    expect(error).toMatchObject({ code: "UNAUTHENTICATED" });
    expect(calls).toEqual({ refresh: 1, me: 1 });
  });

  it("[REQ-AUTH-02] 갱신 후 재시도도 401이면 그대로 돌려주고 반복하지 않는다", async () => {
    let refresh = 0;
    server.use(
      http.get("*/api/me", () => problem(401, "UNAUTHENTICATED")),
      http.post("*/api/auth/refresh", () => {
        refresh += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );

    const { response } = await api.GET("/api/me");

    expect(response.status).toBe(401);
    expect(refresh).toBe(1);
  });

  it("[REQ-AUTH-02] 로그인 실패(401)는 토큰 갱신을 시도하지 않는다", async () => {
    let refresh = 0;
    server.use(
      http.post("*/api/auth/login", () => problem(401, "UNAUTHENTICATED")),
      http.post("*/api/auth/refresh", () => {
        refresh += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );

    const { response } = await api.POST("/api/auth/login", { body: { email: "a@example.com", password: "x" } });

    expect(response.status).toBe(401);
    expect(refresh).toBe(0);
  });

  it("[REQ-AUTH-02] 본문이 있는 요청도 갱신 후 같은 본문으로 다시 보낸다", async () => {
    const bodies: unknown[] = [];
    let renewed = false;
    server.use(
      http.post("*/api/protected-echo", async ({ request }) => {
        bodies.push(await request.json());
        return renewed ? HttpResponse.json({}) : problem(401, "UNAUTHENTICATED");
      }),
      http.post("*/api/auth/refresh", () => {
        renewed = true;
        return new HttpResponse(null, { status: 204 });
      }),
    );

    const { fetchWithRefresh } = await import("./auth-fetch");
    const response = await fetchWithRefresh(
      new Request("http://localhost/api/protected-echo", { method: "POST", body: JSON.stringify({ n: 1 }) }),
    );

    expect(response.status).toBe(200);
    expect(bodies).toEqual([{ n: 1 }, { n: 1 }]);
  });

  it("[TECH] 401이 아닌 오류는 갱신하지 않는다", async () => {
    let refresh = 0;
    server.use(
      http.get("*/api/me", () => problem(403, "FORBIDDEN")),
      http.post("*/api/auth/refresh", () => {
        refresh += 1;
        return new HttpResponse(null, { status: 204 });
      }),
    );

    const { response } = await api.GET("/api/me");

    expect(response.status).toBe(403);
    expect(refresh).toBe(0);
  });
});
