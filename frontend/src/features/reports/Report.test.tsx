import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { InterviewSession } from "@/features/interviews/InterviewSession";
import type { InterviewView } from "@/features/interviews/api";
import { interviewStreamPath } from "@/lib/chunked-text";
import { STATUS_CHANGED } from "@/lib/events";
import { FakeEventSource } from "@/test/fake-event-source";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { type AnswerMetrics, type MetricsSummary, type Report, REPORT_RESOURCE } from "./api";
import { REPORT_MESSAGES, ReportPage } from "./ReportPage";
import { FALLBACK_POLL_MS } from "./useReport";
import { FEEDBACK_CHUNK, FEEDBACK_SNAPSHOT } from "./useFeedbackStream";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, useParams: () => ({ id: "5" }) }));

const METRICS: AnswerMetrics = {
  charCount: 12, sentenceCount: 1, averageSentenceLength: 12, lengthStatus: "SHORT",
  fillerCounts: { 음: 2, 사실: 1 }, fillerTotal: 3, starPresent: ["상황", "행동"], starMissing: ["과제", "결과"],
  starGuides: ["과제: 그때 맡은 역할이나 풀어야 했던 목표를 말해 보세요.", "결과: 행동으로 무엇이 달라졌는지 수치나 변화로 말해 보세요."],
  quantitativeCount: 1,
};

const SUMMARY: MetricsSummary = {
  answerCount: 2, averageCharCount: 10.5, shortCount: 2, longCount: 0, fillerCounts: { 음: 2, 사실: 1 }, fillerTotal: 3,
  quantitativeCount: 1, starMissingCounts: { 상황: 1, 과제: 2, 행동: 0, 결과: 2 }, recommendedMinLength: 300, recommendedMaxLength: 1200,
};

function report(overrides: Partial<Report> = {}): Report {
  return {
    interviewId: 5,
    status: "EVALUATED",
    retryCount: 0,
    retriesLeft: 2,
    totalScore: 67.65,
    grade: "B",
    competencyScores: [
      { competencyName: "문제 해결", weight: 30, score: 4, questionCount: 1 },
      { competencyName: "협업과 소통", weight: 25, score: 3, questionCount: 1 },
    ],
    strengths: ["상황을 구조적으로 설명함"],
    weaknesses: ["결과 수치가 부족함", "역할 설명이 모호함"],
    questions: [
      {
        seq: 1, competencyName: "문제 해결", question: "어려운 문제를 해결한 경험은?", answer: "캐시를 도입했습니다.", skipped: false, timedOut: false,
        followUps: [{ question: "본인 역할은?", answer: "설계를 맡았습니다.", skipped: false, metrics: { ...METRICS, charCount: 8 } }],
        metrics: METRICS,
        score: 4, rationale: "캐시 도입 사실을 말했습니다.", feedback: "수치를 더하면 좋습니다.", improvedAnswer: "응답 시간을 40% 줄인 과정을 순서대로 말합니다.",
      },
      {
        seq: 2, competencyName: "협업과 소통", question: "갈등을 해결한 경험은?", answer: null, skipped: true, timedOut: false,
        followUps: [], score: 1, rationale: "답변을 건너뛰어 1점으로 계산했습니다.", feedback: "", improvedAnswer: "", metrics: null,
      },
    ],
    answerMetrics: SUMMARY,
    evaluatedAt: "2026-12-05T00:10:00Z",
    ...overrides,
  };
}

function serve(initial: Report) {
  let current = initial;
  server.use(http.get("*/api/interviews/5/report", () => HttpResponse.json(current)));
  return { set: (next: Report) => (current = next) };
}

/** SSE 구독이 시작될 때까지 기다린다 (문구가 보였다고 구독이 끝났다고 가정하지 않는다, Issue #38) */
const subscribed = () => waitFor(() => FakeEventSource.latest());

beforeEach(() => {
  FakeEventSource.install();
  server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("리포트", () => {
  it("[REQ-EVAL-04][REQ-SHR-01] 결과(등급과 총점)를 먼저 보여 주고 공유 링크 관리는 그 아래에 둔다", async () => {
    server.use(http.get("*/api/interviews/5/share-links", () => HttpResponse.json([])));
    serve(report());
    render(<ReportPage id={5} />);

    const grade = await screen.findByLabelText("등급");
    const share = await screen.findByRole("heading", { name: "리포트 공유" });
    expect(grade.compareDocumentPosition(share) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  });

  it("[REQ-EVAL-02][REQ-EVAL-03][REQ-EVAL-04] 총점, 등급, 역량별 점수, 강점과 약점, 질문별 피드백을 보여 준다", async () => {
    serve(report());
    render(<ReportPage id={5} />);

    expect(await screen.findByLabelText("등급")).toHaveTextContent("B");
    expect(screen.getByLabelText("총점")).toHaveTextContent("67.65 / 100");
    const competencies = within(screen.getByRole("list", { name: "역량별 점수" })).getAllByRole("listitem");
    expect(competencies[0]).toHaveTextContent("문제 해결");
    expect(competencies[0]).toHaveTextContent("4.00 / 5");
    expect(within(screen.getByRole("region", { name: "강점" })).getAllByRole("listitem")).toHaveLength(1);
    expect(within(screen.getByRole("region", { name: "약점" })).getAllByRole("listitem")).toHaveLength(2);

    const questions = within(screen.getByRole("list", { name: "질문별 피드백" })).getAllByRole("listitem", { name: "" });
    expect(questions[0]).toHaveTextContent("수치를 더하면 좋습니다.");
    expect(questions[0]).toHaveTextContent("응답 시간을 40% 줄인 과정");
    expect(screen.getByRole("list", { name: "질문 1의 꼬리 질문" })).toHaveTextContent("본인 역할은?");
    expect(screen.getByText("건너뛴 질문")).toBeInTheDocument();
  });

  it("[REQ-ANA-01][REQ-ANA-02][REQ-ANA-04] 답변 분석 요약에 평균 길이와 권장 범위, 습관어, 수치 근거, STAR 누락 수를 보여 준다", async () => {
    serve(report());
    render(<ReportPage id={5} />);

    const summary = await screen.findByRole("region", { name: "답변 분석 지표" });
    expect(summary).toHaveTextContent("분석한 답변2개");
    expect(summary).toHaveTextContent("공백 제외 10.5자 (권장 300–1,200자, 짧음 2개, 김 0개)");
    expect(summary).toHaveTextContent("음 2회, 사실 1회");
    expect(summary).toHaveTextContent("수치 근거1회");
    expect(summary).toHaveTextContent("상황 빠짐 1개, 과제 빠짐 2개, 결과 빠짐 2개");
  });

  it("[REQ-ANA-01][REQ-ANA-03] 질문별로 답변 지표와 빠진 STAR 요소 안내를 보여 주고, 건너뛴 질문에는 지표가 없다", async () => {
    serve(report());
    render(<ReportPage id={5} />);

    const line = await screen.findByLabelText("질문 1 답변 지표");
    expect(line).toHaveTextContent("공백 제외 12자 (짧음), 문장 1개, 습관어 음 2회, 사실 1회, 수치 근거 1회");
    const guides = within(screen.getByRole("list", { name: "질문 1 답변 지표 STAR 안내" })).getAllByRole("listitem");
    expect(guides.map((g) => g.textContent)).toEqual(METRICS.starGuides);
    expect(screen.queryByLabelText("질문 2 답변 지표")).not.toBeInTheDocument();
  });

  it("[REQ-ANA-01] 모든 질문을 건너뛰었으면 분석할 답변이 없다고 안내한다", async () => {
    serve(report({ answerMetrics: { ...SUMMARY, answerCount: 0, fillerCounts: {}, fillerTotal: 0, quantitativeCount: 0, shortCount: 0 } }));
    render(<ReportPage id={5} />);

    expect(await screen.findByText(REPORT_MESSAGES.metricsEmpty)).toBeInTheDocument();
  });

  it("[REQ-EVAL-04] 평가 중이면 안내를 보여 주고 SSE 이벤트가 오면 결과를 보여 준다", async () => {
    const api = serve(report({ status: "PENDING", totalScore: null, grade: null, competencyScores: [], questions: [], strengths: [], weaknesses: [] }));
    render(<ReportPage id={5} />);

    expect(await screen.findByText(REPORT_MESSAGES.pending)).toBeInTheDocument();
    const source = await subscribed();
    api.set(report());
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "INTERVIEW_REPORT", resourceId: 5, status: "EVALUATED" }));

    expect(await screen.findByLabelText("등급")).toHaveTextContent("B");
    await waitFor(() => expect(source.closed).toBe(true));
  });

  it("[REQ-EVAL-04] 평가가 아직 만들어지지 않았으면 평가 준비 중을 보여 주고, 평가가 시작되면(SSE) 채점 중으로 바뀐다", async () => {
    const empty = { totalScore: null, grade: null, competencyScores: [], questions: [], strengths: [], weaknesses: [] };
    const api = serve(report({ status: "PREPARING", ...empty }));
    render(<ReportPage id={5} />);

    expect(await screen.findByText(REPORT_MESSAGES.preparing)).toBeInTheDocument();
    const source = await subscribed();
    api.set(report({ status: "PENDING", ...empty }));
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "INTERVIEW_REPORT", resourceId: 5, status: "PENDING" }));

    expect(await screen.findByText(REPORT_MESSAGES.pending)).toBeInTheDocument();
    expect(screen.queryByText(REPORT_MESSAGES.preparing)).not.toBeInTheDocument();
  });

  it("[REQ-EVAL-04] 다른 면접의 이벤트에는 다시 조회하지 않는다", async () => {
    let calls = 0;
    server.use(
      http.get("*/api/interviews/5/report", () => {
        calls += 1;
        return HttpResponse.json(report({ status: "PENDING", totalScore: null, grade: null }));
      }),
    );
    render(<ReportPage id={5} />);
    await screen.findByText(REPORT_MESSAGES.pending);
    const source = await subscribed();
    const before = calls;

    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "INTERVIEW_REPORT", resourceId: 99, status: "EVALUATED" }));
    await new Promise((r) => setTimeout(r, 20));

    expect(calls).toBe(before);
  });

  it("[REQ-EVAL-04] SSE 연결이 실패하면 조회 API를 주기적으로 불러 평가 완료를 확인한다", async () => {
    const api = serve(report({ status: "PENDING", totalScore: null, grade: null }));
    render(<ReportPage id={5} />);
    await screen.findByText(REPORT_MESSAGES.pending);
    const source = await subscribed();

    vi.useFakeTimers({ shouldAdvanceTime: true });
    act(() => source.fail());
    api.set(report());
    await act(async () => {
      await vi.advanceTimersByTimeAsync(FALLBACK_POLL_MS + 10);
    });

    expect(await screen.findByLabelText("등급")).toHaveTextContent("B");
  });

  it("[REQ-EVAL-05] 평가에 실패하면 안내와 재평가 버튼을 보여 주고, 누르면 평가 중으로 바뀐다", async () => {
    const api = serve(report({ status: "EVAL_FAILED", totalScore: null, grade: null, questions: [], competencyScores: [] }));
    let retried = 0;
    server.use(
      http.post("*/api/interviews/5/report/retry", () => {
        retried += 1;
        api.set(report({ status: "PENDING", retryCount: 1, retriesLeft: 1, totalScore: null, grade: null }));
        return HttpResponse.json({ interviewId: 5, status: "PENDING", retryCount: 1 }, { status: 202 });
      }),
    );
    render(<ReportPage id={5} />);

    expect(await screen.findByText(REPORT_MESSAGES.failed)).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("button", { name: "다시 평가 (남은 횟수 2회)" }));

    expect(await screen.findByText(REPORT_MESSAGES.pending)).toBeInTheDocument();
    expect(retried).toBe(1);
  });

  it("[REQ-EVAL-05] 재평가 횟수를 다 쓰면 버튼 대신 안내를 보여 준다", async () => {
    serve(report({ status: "EVAL_FAILED", retryCount: 2, retriesLeft: 0, totalScore: null, grade: null }));
    render(<ReportPage id={5} />);

    expect(await screen.findByText(REPORT_MESSAGES.noRetries)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: /다시 평가/ })).not.toBeInTheDocument();
  });

  it("[REQ-EVAL-05] 재평가 요청이 409면 오류를 보여 준다", async () => {
    serve(report({ status: "EVAL_FAILED", totalScore: null, grade: null }));
    server.use(http.post("*/api/interviews/5/report/retry", () => problem(409, "INVALID_STATE")));
    render(<ReportPage id={5} />);

    await userEvent.setup().click(await screen.findByRole("button", { name: /다시 평가/ }));

    expect(await screen.findByRole("alert")).toHaveTextContent("지금은 할 수 없는 작업입니다.");
  });

  it("[REQ-EVAL-04] 아직 끝나지 않은 면접(409)과 남의 면접(404)은 안내를 보여 준다", async () => {
    server.use(http.get("*/api/interviews/5/report", () => problem(409, "INVALID_STATE")));
    const { unmount } = render(<ReportPage id={5} />);
    expect(await screen.findByRole("alert")).toHaveTextContent(REPORT_MESSAGES.notReady);
    unmount();

    server.use(http.get("*/api/interviews/5/report", () => problem(404, "NOT_FOUND")));
    render(<ReportPage id={5} />);
    expect(await screen.findByRole("alert")).toHaveTextContent(REPORT_MESSAGES.notFound);
  });

  it("[REQ-ITV-07][REQ-EVAL-04] 면접 완료 화면에서 리포트로 이동할 수 있다", async () => {
    const done: InterviewView = {
      id: 5, status: "COMPLETED", step: "ENDED", questionGenerationStatus: "DONE", questionCount: 3, answerCount: 9,
      currentQuestion: null, jobPosting: null, refunded: false, startedAt: "2026-12-05T00:00:00Z",
      lastActivityAt: "2026-12-05T00:10:00Z", expiresAt: null, endedAt: "2026-12-05T00:10:00Z", serverTime: "2026-12-05T00:10:00Z",
    };
    server.use(http.get("*/api/interviews/5", () => HttpResponse.json(done)));
    render(<InterviewSession id={5} />);

    expect(await screen.findByRole("link", { name: "리포트 보기" })).toHaveAttribute("href", "/interviews/5/report");
  });
});

describe("피드백 실시간 표시", () => {
  const FEEDBACK = "수치를 더하면 좋습니다.";
  const PARTS = ["수치를 ", "더하면 ", "좋습니다."];
  const chunk = (index: number, seq = 1) => ({ seq, index, total: PARTS.length, text: PARTS[index] });
  const stream = () => waitFor(() => FakeEventSource.latest(interviewStreamPath(5)));
  const statusChanged = (source: FakeEventSource) =>
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: REPORT_RESOURCE, resourceId: 5, status: "EVALUATED" }));
  const feedbackOf = (seq: number) =>
    within(within(screen.getByRole("list", { name: "질문별 피드백" })).getAllByRole("listitem", { name: "" })[seq - 1]).getByLabelText("피드백");

  /** 채점 중인 리포트에서 시작한다 */
  async function pending() {
    const api = serve(report({ status: "PENDING", totalScore: null, grade: null, competencyScores: [], strengths: [], weaknesses: [], questions: [], answerMetrics: null, evaluatedAt: null }));
    render(<ReportPage id={5} />);
    await screen.findByText(REPORT_MESSAGES.pending);
    return { api, source: await stream(), events: await subscribed() };
  }

  it("[REQ-RT-01] 채점 중이면 면접 스트림에 연결하고, 저장된 피드백을 조각이 오는 대로 늘려 보여 준다", async () => {
    const { api, source, events } = await pending();

    act(() => source.emit(FEEDBACK_CHUNK, chunk(0)));
    expect(await screen.findByLabelText("받고 있는 피드백")).toHaveTextContent("질문 1 피드백: 수치를");

    api.set(report());
    statusChanged(events);
    await waitFor(() => expect(feedbackOf(1)).toHaveTextContent(/^수치를$/));
    expect(feedbackOf(1)).toHaveAttribute("aria-busy", "true");
    act(() => source.emit(FEEDBACK_CHUNK, chunk(1)));
    act(() => source.emit(FEEDBACK_CHUNK, chunk(2)));

    await waitFor(() => expect(feedbackOf(1)).toHaveTextContent(FEEDBACK));
    expect(feedbackOf(1)).toHaveAttribute("aria-busy", "false");
    expect(screen.queryByLabelText("받고 있는 피드백")).not.toBeInTheDocument();
  });

  it("[REQ-RT-02] 다시 연결해 완성본을 받으면 전체 피드백을 한 번만 보여 주고, 다시 온 조각을 두 번 붙이지 않는다", async () => {
    const { api, source, events } = await pending();
    act(() => source.emit(FEEDBACK_CHUNK, chunk(0)));
    act(() => source.emit(FEEDBACK_CHUNK, chunk(0)));
    api.set(report());
    statusChanged(events);
    await waitFor(() => expect(feedbackOf(1)).toHaveTextContent(/^수치를$/));

    act(() => source.open());
    act(() => source.emit(FEEDBACK_SNAPSHOT, { seq: 1, text: FEEDBACK }));
    act(() => source.emit(FEEDBACK_CHUNK, chunk(1)));

    await waitFor(() => expect(feedbackOf(1)).toHaveTextContent(FEEDBACK));
    expect(screen.getAllByText(FEEDBACK)).toHaveLength(1);
  });

  it("[REQ-RT-03] 스트림이 중간에 끊기면 덜 받은 피드백을 남기지 않고 조회한 전체 피드백을 보여 준다", async () => {
    const { api, source, events } = await pending();
    act(() => source.emit(FEEDBACK_CHUNK, chunk(0)));
    await screen.findByLabelText("받고 있는 피드백");

    act(() => source.fail());

    expect(screen.queryByLabelText("받고 있는 피드백")).not.toBeInTheDocument();
    api.set(report());
    statusChanged(events);
    await waitFor(() => expect(feedbackOf(1)).toHaveTextContent(FEEDBACK));
    expect(feedbackOf(1)).toHaveAttribute("aria-busy", "false");
  });

  it("[REQ-RT-01] 처음부터 평가가 끝난 리포트는 면접 스트림에 연결하지 않는다", async () => {
    serve(report());
    render(<ReportPage id={5} />);
    await screen.findByLabelText("등급");

    expect(FakeEventSource.instances.some((s) => s.url === interviewStreamPath(5))).toBe(false);
    expect(feedbackOf(1)).toHaveTextContent(FEEDBACK);
  });
});
