import { render, screen } from "@testing-library/react";
import { afterEach, describe, expect, it, vi } from "vitest";
import nextConfig from "../../next.config";
import { siteUrl } from "@/lib/site";
import NotFound from "./not-found";
import robots from "./robots";
import sitemap from "./sitemap";

afterEach(() => vi.unstubAllEnvs());

describe("검색과 공유용 파일", () => {
  it("[TECH] 운영 주소는 Vercel이 알려 준 운영 도메인이고, 없으면 로컬 주소다", () => {
    vi.stubEnv("VERCEL_PROJECT_PRODUCTION_URL", "app.example");
    expect(siteUrl()).toBe("https://app.example");
    vi.stubEnv("VERCEL_PROJECT_PRODUCTION_URL", "");
    expect(siteUrl()).toBe("http://localhost:3000");
  });

  it("[TECH] robots.txt는 로그인해야 보는 화면과 API를 막고 sitemap 주소를 알린다", () => {
    vi.stubEnv("VERCEL_PROJECT_PRODUCTION_URL", "app.example");
    const { rules, sitemap: url } = robots();
    expect(rules).toMatchObject({ userAgent: "*", allow: "/" });
    expect((rules as { disallow: string[] }).disallow).toEqual(expect.arrayContaining(["/api/", "/admin", "/dashboard", "/interviews"]));
    // 막으면 검색 로봇이 공유 화면의 noindex를 읽지 못한다
    expect((rules as { disallow: string[] }).disallow).not.toContain("/share");
    expect(url).toBe("https://app.example/sitemap.xml");
  });

  it("[TECH] sitemap에는 로그인 없이 보는 화면만 있다", () => {
    vi.stubEnv("VERCEL_PROJECT_PRODUCTION_URL", "app.example");
    expect(sitemap().map((e) => e.url)).toEqual(["https://app.example/", "https://app.example/signup", "https://app.example/login"]);
  });
});

describe("없는 주소", () => {
  it("[TECH] 한국어로 안내하고 첫 화면과 대시보드로 가는 링크를 준다", () => {
    render(<NotFound />);
    expect(screen.getByRole("heading", { level: 1, name: "페이지를 찾을 수 없습니다" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "첫 화면으로" })).toHaveAttribute("href", "/");
    expect(screen.getByRole("link", { name: "대시보드로" })).toHaveAttribute("href", "/dashboard");
  });
});

describe("보안 헤더", () => {
  it("[TECH] 모든 경로에 보안 헤더를 붙이고 X-Powered-By는 끈다", async () => {
    const rules = await nextConfig.headers!();
    const all = rules.find((r) => r.source === "/:path*")!;
    const value = (key: string) => all.headers.find((h) => h.key === key)?.value;
    expect(value("X-Content-Type-Options")).toBe("nosniff");
    expect(value("X-Frame-Options")).toBe("DENY");
    expect(value("Referrer-Policy")).toBe("strict-origin-when-cross-origin");
    expect(value("Content-Security-Policy")).toContain("frame-ancestors 'none'");
    // 음성 답변에 마이크를 쓰므로 같은 출처에는 허용한다
    expect(value("Permissions-Policy")).toContain("microphone=(self)");
    expect(nextConfig.poweredByHeader).toBe(false);
  });
});
