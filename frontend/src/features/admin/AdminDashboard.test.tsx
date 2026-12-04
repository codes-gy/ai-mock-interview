import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { ADMIN_MESSAGES, AdminDashboard, type AdminMetrics } from "./AdminDashboard";

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push: vi.fn() }) }));

const day = {
  date: "2026-12-05", signups: 2, interviewsStarted: 3, interviewsCompleted: 1, interviewsFailed: 1, llmCalls: 3, llmFailures: 1,
  llmErrorRatePercent: 33.33, inputTokens: 60000, outputTokens: 15000, estimatedCostUsd: 0.54, averageLatencyMs: 1001, injectionDetections: 3,
};

const METRICS: AdminMetrics = {
  from: "2026-12-05", to: "2026-12-05", timeZone: "Asia/Seoul", days: [day], totals: day,
  llmByModel: [
    { model: "claude-opus-5-5", calls: 2, inputTokens: 60000, outputTokens: 15000, estimatedCostUsd: 0.54, priced: true },
    { model: "fake", calls: 1, inputTokens: 10, outputTokens: 10, estimatedCostUsd: 0, priced: false },
  ],
  promptVersionScores: [{ promptVersion: "v1", evaluations: 1, averageTotalScore: 67.65 }, { promptVersion: "none", evaluations: 1, averageTotalScore: 0 }],
  injectionBySource: [{ source: "answer", count: 2 }],
  purgeRuns: [{ trigger: "SCHEDULED", startedAt: "2026-12-05T00:00:00Z", finishedAt: "2026-12-05T00:00:02Z", targetCount: 3, deletedCount: 3 }],
  pricing: [{ model: "claude-opus-5-5", inputPerMillionUsd: 4, outputPerMillionUsd: 20 }],
  pricingSource: "https://platform.claude.com/docs/en/about-claude/pricing",
  pricingCheckedOn: "2026-12-04",
};

const asAdmin = () => server.use(http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, role: "ADMIN" })));

describe("운영 대시보드", () => {
  let lastQuery: URLSearchParams | null;
  beforeEach(() => {
    lastQuery = null;
    server.use(
      http.get("*/api/admin/metrics", ({ request }) => {
        lastQuery = new URL(request.url).searchParams;
        return HttpResponse.json(METRICS);
      }),
    );
  });

  it("[REQ-ADM-01][REQ-ADM-02][REQ-ADM-03] 기간 합계, 일별 지표, 모델별 사용량, 프롬프트 버전별 점수, 인젝션, 파기 결과를 보여 준다", async () => {
    asAdmin();
    render(<AdminDashboard />);

    const totals = await screen.findByRole("region", { name: "기간 합계" });
    expect(within(totals).getByLabelText("가입자")).toHaveTextContent("2");
    expect(within(totals).getByLabelText("LLM 오류율")).toHaveTextContent("33.33%");
    expect(within(totals).getByLabelText("추정 비용")).toHaveTextContent("$0.5400");
    const daily = screen.getByRole("table", { name: /일별 지표/ });
    expect(within(daily).getAllByRole("row")[1]).toHaveTextContent("2026-12-05");
    const models = screen.getByRole("table", { name: "모델별 사용량" });
    expect(models).toHaveTextContent("단가 없음");
    expect(screen.getByRole("link", { name: "Anthropic 가격 문서" })).toHaveAttribute("href", METRICS.pricingSource);
    expect(screen.getByText(/2026-12-04 확인/)).toBeInTheDocument();
    expect(screen.getByRole("table", { name: "채점 프롬프트 버전별 평균 점수" })).toHaveTextContent("LLM 미사용(모두 건너뜀)");
    expect(screen.getByRole("table", { name: "인젝션 탐지 (출처별)" })).toHaveTextContent("answer2건");
    expect(screen.getByRole("table", { name: "파기 작업" })).toHaveTextContent("예약33");
  });

  it("[REQ-ADM-01] 날짜를 고르면 그 기간으로 다시 조회한다", async () => {
    asAdmin();
    render(<AdminDashboard />);
    await screen.findByRole("region", { name: "기간 합계" });
    expect(lastQuery?.toString()).toBe("");
    const user = userEvent.setup();

    await user.type(screen.getByLabelText("시작 날짜"), "2026-12-01");
    await user.type(screen.getByLabelText("끝 날짜"), "2026-12-05");
    await user.click(screen.getByRole("button", { name: "조회" }));

    await waitFor(() => expect(lastQuery?.get("from")).toBe("2026-12-01"));
    expect(lastQuery?.get("to")).toBe("2026-12-05");
  });

  it("[REQ-ADM-04] 운영자가 아니면 지표를 요청하지 않고 안내만 보여 준다", async () => {
    server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
    render(<AdminDashboard />);

    expect(await screen.findByRole("alert")).toHaveTextContent(ADMIN_MESSAGES.forbidden);
    expect(lastQuery).toBeNull();
  });

  it("[REQ-ADM-04] 서버가 403을 주면 운영자 전용이라고 안내한다", async () => {
    asAdmin();
    server.use(http.get("*/api/admin/metrics", () => problem(403, "FORBIDDEN")));
    render(<AdminDashboard />);

    expect(await screen.findByRole("alert")).toHaveTextContent(ADMIN_MESSAGES.forbidden);
  });

  it("[REQ-ADM-03] 기간에 인젝션 탐지가 없으면 없다고 보여 준다", async () => {
    asAdmin();
    server.use(http.get("*/api/admin/metrics", () => HttpResponse.json({ ...METRICS, injectionBySource: [] })));
    render(<AdminDashboard />);

    expect(await screen.findByText(ADMIN_MESSAGES.noInjections)).toBeInTheDocument();
  });

  it("[TECH] 좁은 화면에서 칸이 겹치지 않도록 일별 지표 표는 최소 너비를 두고 가로로 스크롤한다", async () => {
    asAdmin();
    render(<AdminDashboard />);

    const scroller = await screen.findByRole("region", { name: "일별 지표 표 (가로 스크롤)" });
    expect(scroller).toHaveAttribute("tabindex", "0"); // 키보드로도 스크롤할 수 있다
    expect(within(scroller).getByRole("table").className).toContain("min-w-");
  });
});
