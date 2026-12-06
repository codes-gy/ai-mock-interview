import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { Dashboard, START_STEPS } from "@/features/auth/Dashboard";
import { SAMPLE_JOB_POSTING, SAMPLE_RESUME } from "@/features/demo/samples";
import { RECENT_MESSAGES } from "@/features/interviews/RecentInterviews";
import { JobPostingForm } from "@/features/job-postings/JobPostingForm";
import { ResumeForm } from "@/features/resumes/ResumeForm";
import { TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { AppHeader, NAV_LINKS } from "./AppHeader";

const nav = vi.hoisted(() => ({ pathname: "/dashboard", replace: vi.fn(), push: vi.fn() }));
vi.mock("next/navigation", () => ({
  useRouter: () => ({ replace: nav.replace, push: nav.push }),
  usePathname: () => nav.pathname,
}));

const asUser = (overrides: Partial<typeof TEST_ME> | Record<string, unknown> = {}) =>
  server.use(http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, ...overrides })));

beforeEach(() => {
  nav.pathname = "/dashboard";
});

describe("공통 머리말", () => {
  it("[TECH] 로그인하면 모든 화면에서 주요 화면으로 가는 링크, 이용권 잔액, 로그아웃이 보인다", async () => {
    asUser({ creditBalance: 2 });
    render(<AppHeader />);

    const links = within(await screen.findByRole("navigation", { name: "주요 화면" })).getAllByRole("link");
    expect(links.map((l) => [l.textContent, l.getAttribute("href")])).toEqual(NAV_LINKS.map((l) => [l.label, l.href]));
    expect(screen.getByRole("link", { name: "이용권 2개" })).toHaveAttribute("href", "/credits");
    expect(screen.getByRole("button", { name: "로그아웃" })).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "운영자" })).not.toBeInTheDocument();
  });

  it("[REQ-AUTH-04] 운영자에게만 운영자 화면 링크를 보여 준다", async () => {
    asUser({ role: "ADMIN" });
    render(<AppHeader />);

    expect(await screen.findByRole("link", { name: "운영자" })).toHaveAttribute("href", "/admin");
  });

  it("[REQ-AUTH-05] 데모 계정이면 데모 표시를 보여 준다", async () => {
    asUser({ isDemo: true });
    render(<AppHeader />);

    expect(await screen.findByText("데모")).toBeInTheDocument();
  });

  it("[TECH] 지금 있는 화면의 링크를 현재 위치로 표시한다 (상세 화면이면 목록 링크)", async () => {
    nav.pathname = "/job-postings/3";
    asUser();
    render(<AppHeader />);

    expect(await screen.findByRole("link", { name: "채용 공고" })).toHaveAttribute("aria-current", "page");
    expect(screen.getByRole("link", { name: "대시보드" })).not.toHaveAttribute("aria-current");
  });

  it("[TECH] 로그인하지 않았으면 주요 화면 대신 로그인과 가입 링크를 보여 준다 (첫 화면에서는 본문에 있으므로 숨김)", async () => {
    nav.pathname = "/share/abc";
    const { unmount } = render(<AppHeader />);
    expect(await screen.findByRole("link", { name: "로그인" })).toHaveAttribute("href", "/login");
    expect(screen.queryByRole("navigation", { name: "주요 화면" })).not.toBeInTheDocument();
    unmount();

    nav.pathname = "/";
    render(<AppHeader />);
    expect(await screen.findByRole("link", { name: "AI 모의면접" })).toHaveAttribute("href", "/");
    expect(screen.queryByRole("link", { name: "로그인" })).not.toBeInTheDocument();
  });

  it("[REQ-CRD-03] 화면을 옮길 때마다 내 정보를 다시 읽어 잔액을 맞춘다", async () => {
    let balance = 3;
    server.use(http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, creditBalance: balance })));
    const { rerender } = render(<AppHeader />);
    await screen.findByRole("link", { name: "이용권 3개" });

    balance = 2;
    nav.pathname = "/interviews/5";
    rerender(<AppHeader />);

    expect(await screen.findByRole("link", { name: "이용권 2개" })).toBeInTheDocument();
  });
});

describe("대시보드", () => {
  it("[TECH] 시작 순서(공고, 이력서, 면접)를 안내한다", async () => {
    asUser();
    render(<Dashboard />);

    const steps = within(await screen.findByRole("navigation", { name: "시작하기" })).getAllByRole("link");
    expect(steps.map((s) => s.getAttribute("href"))).toEqual(START_STEPS.map((s) => s.href));
    // 링크 이름은 제목만이다. 설명 문구가 이름에 섞이면 머리말 링크(예: 채용 공고)와 이름이 겹친다
    for (const step of START_STEPS) expect(screen.getByRole("link", { name: step.label })).toHaveAttribute("href", step.href);
    expect(screen.getByRole("link", { name: START_STEPS[0].label })).toHaveAccessibleDescription(`1단계 ${START_STEPS[0].description}`);
    expect(screen.queryByRole("link", { name: /채용 공고/ })).not.toBeInTheDocument();
  });

  it("[REQ-ITV-06][REQ-EVAL-04] 최근 면접에서 진행 중이면 이어서 답하기, 끝났으면 리포트로 간다", async () => {
    asUser();
    server.use(
      http.get("*/api/interviews", () =>
        HttpResponse.json([
          { id: 7, status: "IN_PROGRESS", jobPostingId: 1, questionCount: 3, startedAt: "2026-12-06T01:00:00Z", endedAt: null },
          { id: 6, status: "EVALUATED", jobPostingId: 1, questionCount: 5, startedAt: "2026-12-05T01:00:00Z", endedAt: "2026-12-05T01:20:00Z" },
          { id: 5, status: "ABANDONED", jobPostingId: 1, questionCount: 3, startedAt: "2026-12-04T01:00:00Z", endedAt: "2026-12-04T01:02:00Z" },
        ]),
      ),
    );
    render(<Dashboard />);

    const rows = within(await screen.findByRole("list", { name: "최근 면접 목록" })).getAllByRole("listitem");
    expect(within(rows[0]).getByRole("link", { name: "이어서 답하기" })).toHaveAttribute("href", "/interviews/7");
    expect(within(rows[1]).getByRole("link", { name: "리포트 열기" })).toHaveAttribute("href", "/interviews/6/report");
    expect(rows[2]).toHaveTextContent("포기");
    expect(within(rows[2]).queryByRole("link")).not.toBeInTheDocument();
  });

  it("[TECH] 본 면접이 없으면 첫 면접을 시작하라고 안내한다", async () => {
    asUser();
    render(<Dashboard />);

    expect(await screen.findByText(RECENT_MESSAGES.empty)).toBeInTheDocument();
  });
});

describe("시연용 예시 채우기", () => {
  it("[REQ-JD-01] 예시 공고 채우기를 누르면 가상 회사의 예시 공고 페이지 주소와 직무, 연차를 입력 칸에 채운다 (서버에는 아직 보내지 않음)", async () => {
    asUser();
    let posted = false;
    server.use(http.post("*/api/job-postings", () => ((posted = true), HttpResponse.json({}))));
    render(<JobPostingForm />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "예시 공고 채우기" }));

    expect(screen.getByLabelText("공고 주소")).toHaveValue(`${window.location.origin}${SAMPLE_JOB_POSTING.pagePath}`);
    expect(SAMPLE_JOB_POSTING.rawText).toContain("가상 회사");
    expect(screen.getByLabelText("지원 직무 (선택)")).toHaveValue(SAMPLE_JOB_POSTING.jobRole);
    expect(screen.getByLabelText("연차 (선택)")).toHaveValue(SAMPLE_JOB_POSTING.years);
    expect(posted).toBe(false);
  });

  it("[REQ-RES-01] 예시 이력서 넣기를 누르면 가상 인물의 예시 PDF를 받아 고른 파일로 넣고, 아직 올리지는 않는다", async () => {
    asUser();
    // 예시 PDF는 public 폴더의 정적 파일이다. jsdom의 파일 본문은 MSW가 읽지 못하므로 fetch를 대신 받는다
    const original = globalThis.fetch;
    const requested: string[] = [];
    vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
      // 앱은 상대 경로("/samples/...")로 부르므로 Request를 만들지 않고 주소와 방식만 읽는다
      const url = input instanceof Request ? input.url : input.toString();
      const method = input instanceof Request ? input.method : (init?.method ?? "GET");
      const path = new URL(url, "http://localhost").pathname;
      requested.push(`${method} ${path}`);
      if (path === SAMPLE_RESUME.fileUrl) return new Response(new Blob(["%PDF-1.7 sample"], { type: "application/pdf" }));
      return original(input, init);
    });
    render(<ResumeForm />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "예시 이력서 넣기" }));

    expect(await screen.findByText(`고른 파일: ${SAMPLE_RESUME.fileName}`)).toBeInTheDocument();
    expect(SAMPLE_RESUME.fileName).toContain("가상 인물");
    expect(screen.getByLabelText("제목 (선택)")).toHaveValue(SAMPLE_RESUME.title);
    expect(requested).toContain(`GET ${SAMPLE_RESUME.fileUrl}`);
    expect(requested.some((r) => r.startsWith("POST /api/resumes"))).toBe(false);
    vi.unstubAllGlobals();
  });
});
