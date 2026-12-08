import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { RESULTS_MESSAGES, ResultsPage } from "./ResultsPage";

const router = { push: vi.fn(), replace: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/results" }));

const interviews = [
  { id: 3, jobPostingId: 10, questionCount: 5, startedAt: "2026-12-07T01:00:00Z", endedAt: null, status: "IN_PROGRESS" },
  { id: 2, jobPostingId: 11, questionCount: 3, startedAt: "2026-12-06T01:00:00Z", endedAt: "2026-12-06T01:20:00Z", status: "EVALUATED" },
  { id: 1, jobPostingId: 99, questionCount: 3, startedAt: "2026-12-05T01:00:00Z", endedAt: "2026-12-05T01:20:00Z", status: "EVALUATED" },
];

const growth = {
  sessions: [
    { interviewId: 1, round: 1, totalScore: 62.5, grade: "C", completedAt: "2026-12-05T01:25:00Z", competencyScores: [] },
    { interviewId: 2, round: 2, totalScore: 81.25, grade: "A", completedAt: "2026-12-06T01:25:00Z", competencyScores: [] },
  ],
  competencyTrends: [],
  weakCompetencies: [],
  weakThreshold: 3,
  window: 3,
};

const postings = [
  { id: 10, excerpt: "그린마루 테크 백엔드 개발자 채용", jobRole: "백엔드 개발자", yearsOfExperience: 3, analysisStatus: "DONE", competencyCount: 4, createdAt: "2026-12-01T00:00:00Z" },
  { id: 11, excerpt: "데이터 엔지니어 채용", jobRole: null, yearsOfExperience: null, analysisStatus: "DONE", competencyCount: 3, createdAt: "2026-12-01T00:00:00Z" },
];

beforeEach(() => {
  server.use(
    http.get("*/api/me", () => HttpResponse.json(TEST_ME)),
    http.get("*/api/interviews", () => HttpResponse.json(interviews)),
    http.get("*/api/growth", () => HttpResponse.json(growth)),
    http.get("*/api/job-postings", () => HttpResponse.json(postings)),
  );
});

describe("면접 결과", () => {
  it("[REQ-GRW-03] 본 면접을 최신순으로 공고, 상태, 등급과 총점과 함께 보여 주고 결과로 가는 링크를 둔다", async () => {
    render(<ResultsPage />);

    const list = await screen.findByRole("list", { name: "면접 결과 목록" });
    const rows = within(list).getAllByRole("listitem");
    expect(rows).toHaveLength(3);
    expect(rows[0]).toHaveTextContent("백엔드 개발자");
    expect(rows[0]).toHaveTextContent("진행 중");
    expect(within(rows[0]).getByRole("link", { name: /이어서 답하기/ })).toHaveAttribute("href", "/interviews/3");
    expect(rows[1]).toHaveTextContent("데이터 엔지니어 채용"); // 직무가 없으면 공고 앞부분
    expect(rows[1]).toHaveTextContent("A");
    expect(rows[1]).toHaveTextContent("81.25");
    expect(within(rows[1]).getByRole("link", { name: /리포트 보기/ })).toHaveAttribute("href", "/interviews/2/report");
    expect(rows[2]).toHaveTextContent(RESULTS_MESSAGES.deletedPosting); // 목록에서 지운 공고
  });

  it("[REQ-GRW-03] 맨 위에 본 면접 수, 평가 완료 수, 평균 총점, 최고 등급을 실제 기록으로 보여 준다", async () => {
    render(<ResultsPage />);

    const summary = await screen.findByRole("region", { name: "결과 요약" });
    expect(within(summary).getByText("본 면접").parentElement).toHaveTextContent("3회");
    expect(within(summary).getByText("평가 완료").parentElement).toHaveTextContent("2회");
    expect(within(summary).getByText("평균 총점").parentElement).toHaveTextContent("71.88");
    expect(within(summary).getByText("최고 등급").parentElement).toHaveTextContent("A");
  });

  it("[REQ-GRW-03] 평가 완료만 골라 볼 수 있다", async () => {
    render(<ResultsPage />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "평가 완료 2" }));

    const rows = within(screen.getByRole("list", { name: "면접 결과 목록" })).getAllByRole("listitem");
    expect(rows).toHaveLength(2);
    expect(screen.getByRole("button", { name: "평가 완료 2" })).toHaveAttribute("aria-pressed", "true");
  });

  it("[REQ-ITV-06][REQ-EVAL-04] 진행 중이면 이어서 답하기, 끝났으면 리포트, 포기한 면접은 기록으로 간다", async () => {
    server.use(
      http.get("*/api/interviews", () =>
        HttpResponse.json([
          { id: 7, status: "IN_PROGRESS", jobPostingId: 10, questionCount: 3, startedAt: "2026-12-06T01:00:00Z", endedAt: null },
          { id: 6, status: "COMPLETED", jobPostingId: 10, questionCount: 5, startedAt: "2026-12-05T01:00:00Z", endedAt: "2026-12-05T01:20:00Z" },
          { id: 5, status: "ABANDONED", jobPostingId: 10, questionCount: 3, startedAt: "2026-12-04T01:00:00Z", endedAt: "2026-12-04T01:02:00Z" },
        ]),
      ),
    );
    render(<ResultsPage />);

    const rows = within(await screen.findByRole("list", { name: "면접 결과 목록" })).getAllByRole("listitem");
    expect(within(rows[0]).getByRole("link", { name: /이어서 답하기/ })).toHaveAttribute("href", "/interviews/7");
    expect(within(rows[1]).getByRole("link", { name: /리포트 보기/ })).toHaveAttribute("href", "/interviews/6/report");
    expect(rows[2]).toHaveTextContent("포기");
    expect(within(rows[2]).getByRole("link", { name: /기록 보기/ })).toHaveAttribute("href", "/interviews/5");
  });

  it("[REQ-GRW-03] 경계 본 면접이 없으면 첫 면접을 시작하라고 안내한다", async () => {
    server.use(
      http.get("*/api/interviews", () => HttpResponse.json([])),
      http.get("*/api/growth", () => HttpResponse.json({ ...growth, sessions: [] })),
    );
    render(<ResultsPage />);

    expect(await screen.findByText(RESULTS_MESSAGES.empty)).toBeInTheDocument();
    expect(screen.getAllByRole("link", { name: "면접 시작" }).length).toBeGreaterThan(0);
    expect(screen.getByRole("region", { name: "결과 요약" })).toHaveTextContent("기록 없음");
  });
});
