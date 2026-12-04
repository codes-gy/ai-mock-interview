import { render, screen, within } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { describe, expect, it } from "vitest";
import { problem } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { type Growth, GROWTH_MESSAGES, GrowthPanel } from "./GrowthPanel";

function growth(overrides: Partial<Growth> = {}): Growth {
  return {
    sessions: [
      { round: 1, interviewId: 11, completedAt: "2026-12-05T00:00:00Z", totalScore: 26.47, grade: "D", competencyScores: [] },
      { round: 2, interviewId: 12, completedAt: "2026-12-06T00:00:00Z", totalScore: 67.65, grade: "B", competencyScores: [] },
    ],
    competencyTrends: [
      { competencyName: "문제 해결", points: [{ round: 1, score: 4 }, { round: 2, score: 4 }] },
      { competencyName: "협업과 소통", points: [{ round: 2, score: 3 }] },
    ],
    weakCompetencies: [{ competencyName: "기술 깊이", average: 1.5, sampleCount: 2 }],
    weakThreshold: 3,
    window: 3,
    ...overrides,
  };
}

const serve = (g: Growth) => server.use(http.get("*/api/growth", () => HttpResponse.json(g)));

describe("성장 추적", () => {
  it("[REQ-GRW-01] 회차별 총점을 차트와 표로 보여 주고 차트에는 요약 문장이 있다", async () => {
    serve(growth());
    render(<GrowthPanel />);

    const chart = await screen.findByRole("img", { name: /총점 추이/ });
    expect(chart).toHaveAccessibleName("총점 추이: 2회, 1회차 26.47점에서 2회차 67.65점");
    expect(chart.querySelectorAll("circle")).toHaveLength(2);
    const rows = within(screen.getByRole("table", { name: "회차별 총점과 등급" })).getAllByRole("row");
    expect(rows[1]).toHaveTextContent("1회차26.47D");
    expect(rows[2]).toHaveTextContent("2회차67.65B");
  });

  it("[REQ-GRW-01] 역량별 점수 추이를 회차 열로 보여 주고 그 회차에 없던 역량은 -로 표시한다", async () => {
    serve(growth());
    render(<GrowthPanel />);

    const table = await screen.findByRole("table", { name: "역량별 점수 (1–5)" });
    const rows = within(table).getAllByRole("row");
    expect(rows[1]).toHaveTextContent("문제 해결4.004.00");
    expect(rows[2]).toHaveTextContent("협업과 소통-3.00");
  });

  it("[REQ-GRW-02] 약한 역량과 다음 면접에서 먼저 묻는다는 안내를 보여 준다", async () => {
    serve(growth());
    render(<GrowthPanel />);

    const weak = await screen.findByRole("region", { name: "약한 역량" });
    expect(weak).toHaveTextContent(GROWTH_MESSAGES.weakIntro);
    expect(weak).toHaveTextContent("기술 깊이: 최근 2회 평균 1.50점");
  });

  it("[REQ-GRW-02] 약한 역량이 없으면 없다고 보여 준다", async () => {
    serve(growth({ weakCompetencies: [] }));
    render(<GrowthPanel />);

    expect(await screen.findByText(GROWTH_MESSAGES.noWeak)).toBeInTheDocument();
  });

  it("[REQ-GRW-01][REQ-GRW-02] 면접 기록이 0회면 빈 안내를 보여 준다", async () => {
    serve(growth({ sessions: [], competencyTrends: [], weakCompetencies: [] }));
    render(<GrowthPanel />);

    expect(await screen.findByText(GROWTH_MESSAGES.empty)).toBeInTheDocument();
    expect(screen.queryByRole("img")).not.toBeInTheDocument();
  });

  it("[REQ-GRW-01] 면접 기록이 1회면 점 하나만 그린다", async () => {
    serve(growth({ sessions: [growth().sessions[0]] }));
    render(<GrowthPanel />);

    const chart = await screen.findByRole("img", { name: /총점 추이/ });
    expect(chart.querySelectorAll("circle")).toHaveLength(1);
    expect(chart.querySelector("polyline")).toBeNull();
  });

  it("[REQ-GRW-01] 불러오지 못하면 오류를 보여 준다", async () => {
    server.use(http.get("*/api/growth", () => problem(500, "INTERNAL_ERROR")));
    render(<GrowthPanel />);

    expect(await screen.findByRole("alert")).toHaveTextContent("일시적인 오류가 발생했습니다.");
  });
});
