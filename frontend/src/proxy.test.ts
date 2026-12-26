// @vitest-environment node
import { NextRequest } from "next/server";
import { afterEach, describe, expect, it, vi } from "vitest";
import { config, proxy } from "./proxy";

/** NextResponse.next가 백엔드로 넘길 요청 머리말 */
function forwarded(headers: Record<string, string>) {
  const response = proxy(new NextRequest("https://app.example/api/auth/login", { method: "POST", headers }));
  return (name: string) => response.headers.get(`x-middleware-request-${name}`);
}

afterEach(() => vi.unstubAllEnvs());

describe("접속자 IP 전달", () => {
  it("[REQ-AUTH-06] 비밀 값이 있으면 접속자 IP와 비밀 값을 백엔드로 넘긴다", () => {
    vi.stubEnv("PROXY_SECRET", "secret-value");
    const header = forwarded({ "x-real-ip": "203.0.113.7", "x-forwarded-for": "198.51.100.1" });
    expect(header("x-client-ip")).toBe("203.0.113.7");
    expect(header("x-proxy-secret")).toBe("secret-value");
  });

  it("[REQ-AUTH-06] x-real-ip가 없으면 꾸밀 수 있는 x-forwarded-for를 쓰지 않고 아무것도 넘기지 않는다", () => {
    vi.stubEnv("PROXY_SECRET", "secret-value");
    const header = forwarded({ "x-forwarded-for": "203.0.113.7, 10.0.0.1" });
    expect(header("x-client-ip")).toBeNull();
    expect(header("x-proxy-secret")).toBeNull();
  });

  it("[REQ-AUTH-06] 브라우저가 직접 보낸 IP와 비밀 값 머리말은 버린다", () => {
    vi.stubEnv("PROXY_SECRET", "");
    const header = forwarded({ "x-client-ip": "1.1.1.1", "x-proxy-secret": "guess", "x-real-ip": "203.0.113.7" });
    expect(header("x-client-ip")).toBeNull();
    expect(header("x-proxy-secret")).toBeNull();
  });

  it("[REQ-AUTH-06] 운영에 비밀 값이 없으면 오류 로그를 남기고, 로컬에서는 남기지 않는다", () => {
    const log = vi.spyOn(console, "error").mockImplementation(() => undefined);
    vi.stubEnv("PROXY_SECRET", "");
    vi.stubEnv("VERCEL_ENV", "");
    forwarded({ "x-real-ip": "203.0.113.7" });
    expect(log).not.toHaveBeenCalled();

    vi.stubEnv("VERCEL_ENV", "production");
    forwarded({ "x-real-ip": "203.0.113.7" });
    expect(log).toHaveBeenCalledWith(expect.stringContaining("PROXY_SECRET"));
    log.mockRestore();
  });

  it("[TECH] 로그인과 가입 요청에만 끼어든다", () => {
    expect(config.matcher).toEqual(["/api/auth/login", "/api/auth/signup"]);
  });
});
