import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { AppHeader } from "@/features/layout/AppHeader";
import { Dashboard } from "./Dashboard";
import { DemoLoginButton } from "./DemoLoginButton";
import { RedirectIfAuthenticated } from "./RequireAuth";
import { AUTH_MESSAGES } from "./session";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/dashboard" }));

beforeEach(() => {
  router.replace.mockReset();
});

describe("로그인 여부에 따른 이동", () => {
  it("[REQ-AUTH-02] 로그인하지 않은 상태로 대시보드에 오면 로그인 화면으로 보낸다", async () => {
    render(<Dashboard />);

    expect(screen.getByText("로그인 상태를 확인하고 있습니다…")).toBeInTheDocument();
    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/login"));
  });

  it("[REQ-AUTH-02] 로그인한 사용자는 대시보드에서 내 정보를 본다", async () => {
    server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
    render(<Dashboard />);

    expect(await screen.findByLabelText("내 정보")).toHaveTextContent("user@example.com");
    expect(screen.queryByText(/데모 계정입니다/)).not.toBeInTheDocument();
    expect(router.replace).not.toHaveBeenCalled();
  });

  it("[REQ-AUTH-02] 액세스 토큰이 만료돼도 갱신에 성공하면 대시보드에 머문다", async () => {
    let renewed = false;
    server.use(
      http.get("*/api/me", () => (renewed ? HttpResponse.json(TEST_ME) : problem(401, "UNAUTHENTICATED"))),
      http.post("*/api/auth/refresh", () => ((renewed = true), new HttpResponse(null, { status: 204 }))),
    );
    render(<Dashboard />);

    expect(await screen.findByLabelText("내 정보")).toHaveTextContent("user@example.com");
    expect(router.replace).not.toHaveBeenCalled();
  });

  it("[TECH] 내 정보 조회가 서버 오류면 오류 메시지를 보여 주고 로그인 화면으로 보내지 않는다", async () => {
    server.use(http.get("*/api/me", () => problem(500, "INTERNAL_ERROR")));
    render(<Dashboard />);

    expect(await screen.findByRole("alert")).toHaveTextContent("일시적인 오류가 발생했습니다.");
    expect(router.replace).not.toHaveBeenCalled();
  });

  // 로그아웃 버튼은 대시보드에서 모든 화면의 공통 머리말로 옮겼다 (Issue #81)
  it("[REQ-AUTH-02] 공통 머리말에서 로그아웃하면 로그아웃 API를 부르고 로그인 화면으로 보낸다", async () => {
    let loggedOut = false;
    server.use(
      http.get("*/api/me", () => HttpResponse.json(TEST_ME)),
      http.post("*/api/auth/logout", () => ((loggedOut = true), new HttpResponse(null, { status: 204 }))),
    );
    render(<AppHeader />);

    await userEvent.setup().click(await screen.findByRole("button", { name: "로그아웃" }));

    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/login"));
    expect(loggedOut).toBe(true);
  });

  it("[REQ-AUTH-02] 이미 로그인한 사용자가 로그인, 가입 화면에 오면 대시보드로 보낸다", async () => {
    server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
    render(<RedirectIfAuthenticated />);

    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/dashboard"));
  });

  it("[REQ-AUTH-02] 로그인하지 않았으면 로그인, 가입 화면에 그대로 둔다", async () => {
    let checked = false;
    server.use(http.get("*/api/me", () => ((checked = true), problem(401, "UNAUTHENTICATED"))));
    render(<RedirectIfAuthenticated />);

    await vi.waitFor(() => expect(checked).toBe(true));
    expect(router.replace).not.toHaveBeenCalled();
  });
});

describe("데모 로그인", () => {
  it("[REQ-AUTH-05] 데모 버튼 한 번으로 로그인하고 대시보드로 이동하며 데모 계정임을 표시한다", async () => {
    server.use(
      http.post("*/api/auth/demo", () => HttpResponse.json({ ...TEST_ME, isDemo: true })),
      http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, isDemo: true })),
    );
    render(<DemoLoginButton />);

    await userEvent.setup().click(screen.getByRole("button", { name: "데모 계정으로 바로 시작" }));
    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/dashboard"));

    render(<Dashboard />);
    expect(await screen.findByText(/데모 계정입니다/)).toBeInTheDocument();
  });

  it("[REQ-AUTH-05] 데모 로그인이 꺼져 있으면(404) 사용할 수 없다고 알려 준다", async () => {
    server.use(http.post("*/api/auth/demo", () => problem(404, "NOT_FOUND")));
    render(<DemoLoginButton />);

    await userEvent.setup().click(screen.getByRole("button", { name: "데모 계정으로 바로 시작" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(AUTH_MESSAGES.demoUnavailable);
    expect(router.replace).not.toHaveBeenCalled();
  });
});
