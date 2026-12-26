import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { Activity } from "react";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { JobPostingSummary } from "@/features/job-postings/api";
import { STATUS_CHANGED } from "@/lib/events";
import { FakeEventSource } from "@/test/fake-event-source";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import type { CurrentQuestion, InterviewView } from "./api";
import { InterviewSession, SESSION_MESSAGES } from "./InterviewSession";
import { InterviewStartForm, START_MESSAGES } from "./InterviewStartForm";
import { FALLBACK_POLL_MS } from "./useInterview";
import { QUESTION_CHUNK, QUESTION_SNAPSHOT, questionStreamPath } from "./useQuestionStream";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, useParams: () => ({ id: "5" }) }));

const loggedIn = () => http.get("*/api/me", () => HttpResponse.json(TEST_ME));

const POSTINGS: JobPostingSummary[] = [
  { id: 3, excerpt: "분석 중인 공고", jobRole: null, yearsOfExperience: null, analysisStatus: "PENDING", competencyCount: 0, createdAt: "2026-12-05T00:02:00Z" },
  { id: 2, excerpt: "백엔드 개발자 채용", jobRole: "백엔드", yearsOfExperience: 3, analysisStatus: "DONE", competencyCount: 4, createdAt: "2026-12-05T00:01:00Z" },
];

function question(overrides: Partial<CurrentQuestion> = {}): CurrentQuestion {
  return {
    id: 11,
    seq: 1,
    followUpIndex: 0,
    competencyName: "문제 해결",
    text: "어려운 문제를 해결한 경험을 말해 주세요.",
    source: "JD",
    askedAt: "2026-12-05T00:00:00Z",
    deadline: "2026-12-05T00:03:00Z",
    timeLimitSeconds: 180,
    remainingMillis: 180_000,
    ...overrides,
  };
}

function interview(overrides: Partial<InterviewView> = {}): InterviewView {
  return {
    id: 5,
    status: "IN_PROGRESS",
    step: "ANSWERING",
    questionGenerationStatus: "DONE",
    questionCount: 3,
    answerCount: 0,
    currentQuestion: question(),
    jobPosting: { id: 2, rawText: "백엔드 개발자를 찾습니다.", jobRole: "백엔드", yearsOfExperience: 3, deleted: false },
    refunded: false,
    startedAt: "2026-12-05T00:00:00Z",
    lastActivityAt: "2026-12-05T00:00:00Z",
    expiresAt: "2026-12-06T00:00:00Z",
    endedAt: null,
    serverTime: "2026-12-05T00:00:00Z",
    ...overrides,
  };
}

/** SSE 구독이 시작될 때까지 기다린다. 문구가 보였다고 구독이 끝났다고 가정하지 않는다 (Issue #38) */
const subscribed = () => waitFor(() => FakeEventSource.latest());

beforeEach(() => {
  router.replace.mockReset();
  router.push.mockReset();
  FakeEventSource.install();
  server.use(loggedIn());
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

describe("면접 시작", () => {
  async function renderForm() {
    server.use(http.get("*/api/job-postings", () => HttpResponse.json(POSTINGS)));
    render(<InterviewStartForm />);
    return screen.findByLabelText("공고");
  }

  it("[REQ-ITV-01] 분석이 끝난 공고만 고를 수 있고, 고른 공고와 질문 수로 시작한 뒤 면접 화면으로 간다", async () => {
    let body: unknown;
    server.use(
      http.post("*/api/interviews", async ({ request }) => {
        body = await request.json();
        return HttpResponse.json({ id: 5, status: "IN_PROGRESS", questionGenerationStatus: "PENDING" }, { status: 202 });
      }),
    );
    const select = await renderForm();
    const user = userEvent.setup();

    expect(screen.getAllByRole("option").map((o) => o.textContent)).toEqual(["백엔드 개발자 채용 (백엔드)"]);
    expect(select).toHaveValue("2");
    expect(screen.getByLabelText("질문 수")).toHaveValue(5);
    await user.clear(screen.getByLabelText("질문 수"));
    await user.type(screen.getByLabelText("질문 수"), "7");
    await user.click(screen.getByRole("button", { name: "면접 시작" }));

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/interviews/5"));
    expect(body).toEqual({ jobPostingId: 2, questionCount: 7 });
  });

  it.each([
    ["2", false],
    ["3", true],
    ["10", true],
    ["11", false],
  ])("[REQ-ITV-01] 질문 수 %s개는 %s", async (value, allowed) => {
    let requested = false;
    server.use(
      http.post("*/api/interviews", () => {
        requested = true;
        return HttpResponse.json({ id: 5, status: "IN_PROGRESS", questionGenerationStatus: "PENDING" }, { status: 202 });
      }),
    );
    await renderForm();
    const user = userEvent.setup();

    await user.clear(screen.getByLabelText("질문 수"));
    await user.type(screen.getByLabelText("질문 수"), value);
    await user.click(screen.getByRole("button", { name: "면접 시작" }));

    if (allowed) {
      await vi.waitFor(() => expect(requested).toBe(true));
    } else {
      expect(await screen.findByText(START_MESSAGES.questionCount)).toBeInTheDocument();
      expect(requested).toBe(false);
    }
  });

  it("[REQ-ITV-01] 분석이 끝난 공고가 없으면 공고 등록으로 안내한다", async () => {
    server.use(http.get("*/api/job-postings", () => HttpResponse.json([POSTINGS[0]])));
    render(<InterviewStartForm />);

    expect(await screen.findByText(START_MESSAGES.noPosting)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "공고 등록" })).toHaveAttribute("href", "/job-postings/new");
  });

  it("[REQ-ITV-01][REQ-CRD-03] 이용권이 없으면(402) 충전 안내를 보여 준다", async () => {
    server.use(http.post("*/api/interviews", () => problem(402, "CREDIT_INSUFFICIENT")));
    await renderForm();

    await userEvent.setup().click(screen.getByRole("button", { name: "면접 시작" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(START_MESSAGES.noCredit);
    expect(screen.getByRole("link", { name: "이용권 보기" })).toHaveAttribute("href", "/credits");
    expect(router.push).not.toHaveBeenCalled();
  });

  it("[REQ-ITV-01] 진행 중인 면접이 있으면(409) 안내와 이어하기 링크를 보여 준다", async () => {
    server.use(
      http.post("*/api/interviews", () => problem(409, "INVALID_STATE")),
      http.get("*/api/interviews", () =>
        HttpResponse.json([{ id: 4, status: "IN_PROGRESS", jobPostingId: 2, questionCount: 5, startedAt: "2026-12-05T00:00:00Z", endedAt: null }]),
      ),
    );
    await renderForm();

    await userEvent.setup().click(screen.getByRole("button", { name: "면접 시작" }));

    expect(await screen.findByText(START_MESSAGES.inProgress)).toBeInTheDocument();
    expect(await screen.findByRole("link", { name: "진행 중인 면접 이어하기" })).toHaveAttribute("href", "/interviews/4");
  });

  it("[TECH] 시작 후 다른 화면으로 갔다가 돌아오면(Activity로 숨겨졌다 다시 보임) 시작하는 중 상태가 남지 않는다", async () => {
    // Next.js cacheComponents는 떠난 화면을 <Activity mode="hidden">으로 숨겨 상태를 남긴다
    server.use(
      http.get("*/api/job-postings", () => HttpResponse.json(POSTINGS)),
      http.post("*/api/interviews", () => new Promise<never>(() => undefined)), // 응답 전에 화면을 떠난다
    );
    const view = (mode: "visible" | "hidden") => (
      <Activity mode={mode}>
        <InterviewStartForm />
      </Activity>
    );
    const { rerender } = render(view("visible"));
    await screen.findByLabelText("공고");
    await userEvent.setup().click(screen.getByRole("button", { name: "면접 시작" }));
    expect(await screen.findByRole("button", { name: "시작하는 중…" })).toBeDisabled();

    rerender(view("hidden"));
    rerender(view("visible"));

    expect(await screen.findByRole("button", { name: "면접 시작" })).toBeEnabled();
  });

  it("[REQ-LLM-08] 서비스 전체 AI 사용량 상한이면(429) 서버가 알려 준 이유를 보여 준다", async () => {
    const detail = "오늘 서비스에서 쓸 수 있는 AI 사용량을 모두 썼습니다. 한국 시간 자정 이후에 다시 이용해 주세요";
    server.use(http.post("*/api/interviews", () => problem(429, "RATE_LIMITED", detail)));
    await renderForm();

    await userEvent.setup().click(screen.getByRole("button", { name: "면접 시작" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(detail);
  });

  it("[REQ-LLM-06] 하루 시작 상한을 넘으면(429) 그 이유를 알려 준다", async () => {
    server.use(http.post("*/api/interviews", () => problem(429, "RATE_LIMITED")));
    await renderForm();

    await userEvent.setup().click(screen.getByRole("button", { name: "면접 시작" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(START_MESSAGES.rateLimited);
  });
});

describe("면접 진행", () => {
  /** 조회 API가 돌려줄 상태를 테스트 중에 바꿀 수 있게 한다 */
  function serve(initial: InterviewView) {
    let current = initial;
    let calls = 0;
    server.use(
      http.get("*/api/interviews/5", () => {
        calls += 1;
        return HttpResponse.json(current);
      }),
    );
    return { set: (next: InterviewView) => (current = next), calls: () => calls };
  }

  it("[REQ-ITV-01] 질문을 만드는 중이면 안내를 보여 주고 SSE 이벤트가 오면 첫 질문을 보여 준다", async () => {
    const api = serve(interview({ step: "GENERATING_QUESTIONS", questionGenerationStatus: "PENDING", currentQuestion: null }));
    render(<InterviewSession id={5} />);

    expect(await screen.findByText(SESSION_MESSAGES.generatingQuestions)).toBeInTheDocument();
    const source = await subscribed();
    api.set(interview());
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "INTERVIEW", resourceId: 5, status: "IN_PROGRESS" }));

    expect(await screen.findByRole("heading", { name: question().text })).toBeInTheDocument();
    expect(screen.getByText(/질문 1 \/ 3/)).toBeInTheDocument();
    await waitFor(() => expect(source.closed).toBe(true));
  });

  it("[REQ-ITV-01] SSE 연결이 실패하면 조회 API를 주기적으로 불러 질문 준비를 확인한다", async () => {
    const api = serve(interview({ step: "GENERATING_QUESTIONS", questionGenerationStatus: "PENDING", currentQuestion: null }));
    render(<InterviewSession id={5} />);
    await screen.findByText(SESSION_MESSAGES.generatingQuestions);
    const source = await subscribed();

    vi.useFakeTimers({ shouldAdvanceTime: true });
    act(() => source.fail());
    api.set(interview());
    await act(async () => {
      await vi.advanceTimersByTimeAsync(FALLBACK_POLL_MS + 10);
    });

    expect(await screen.findByRole("heading", { name: question().text })).toBeInTheDocument();
  });

  it("[REQ-ITV-02][REQ-ITV-03] 답변을 제출하면 멱등 키와 함께 보내고, 꼬리 질문 생성을 기다린 뒤 꼬리 질문을 보여 준다", async () => {
    const api = serve(interview());
    let sent: { body: unknown; key: string | null } | undefined;
    const generating = interview({ step: "GENERATING_FOLLOW_UP", currentQuestion: null, answerCount: 1 });
    server.use(
      http.post("*/api/interviews/5/answers", async ({ request }) => {
        sent = { body: await request.json(), key: request.headers.get("Idempotency-Key") };
        return HttpResponse.json(
          { answerId: 1, questionId: 11, skipped: false, timedOut: false, submittedAt: "2026-12-05T00:01:00Z", interview: generating },
          { status: 202 },
        );
      }),
    );
    render(<InterviewSession id={5} />);
    const user = userEvent.setup();

    await user.type(await screen.findByLabelText("답변"), "캐시를 도입해 응답 시간을 줄였습니다.");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));

    expect(await screen.findByText(SESSION_MESSAGES.generatingFollowUp)).toBeInTheDocument();
    expect(sent?.body).toEqual({ questionId: 11, text: "캐시를 도입해 응답 시간을 줄였습니다." });
    expect(sent?.key).toMatch(/.+/);

    const source = await subscribed();
    api.set(interview({ currentQuestion: question({ id: 12, followUpIndex: 1, text: "본인이 맡은 역할은 무엇이었나요?" }), answerCount: 1 }));
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "INTERVIEW", resourceId: 5, status: "IN_PROGRESS" }));

    expect(await screen.findByRole("heading", { name: "본인이 맡은 역할은 무엇이었나요?" })).toBeInTheDocument();
    expect(screen.getByText("꼬리 질문 1")).toBeInTheDocument();
    expect(screen.getByLabelText("답변")).toHaveValue(""); // 새 질문은 빈 입력으로 시작한다
  });

  it("[REQ-ITV-05] 제출이 실패해 다시 보내면 같은 멱등 키를 쓴다", async () => {
    serve(interview());
    const keys: (string | null)[] = [];
    server.use(
      http.post("*/api/interviews/5/answers", ({ request }) => {
        keys.push(request.headers.get("Idempotency-Key"));
        return keys.length === 1
          ? problem(500, "INTERNAL_ERROR")
          : HttpResponse.json(
              { answerId: 1, questionId: 11, skipped: false, timedOut: false, submittedAt: "2026-12-05T00:01:00Z", interview: interview({ currentQuestion: question({ id: 13, seq: 2 }) }) },
              { status: 202 },
            );
      }),
    );
    render(<InterviewSession id={5} />);
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("답변"), "답변입니다");

    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("일시적인 오류가 발생했습니다.");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));

    await screen.findByText(/질문 2 \/ 3/);
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBe(keys[1]);
  });

  it("[REQ-ITV-02] 3,001자 답변은 보내지 않고 길이 규칙을 안내한다", async () => {
    serve(interview());
    let requested = false;
    server.use(http.post("*/api/interviews/5/answers", () => ((requested = true), HttpResponse.json({}))));
    render(<InterviewSession id={5} />);
    const user = userEvent.setup();

    await user.click(await screen.findByLabelText("답변"));
    await user.paste("가".repeat(3_001));
    await user.click(screen.getByRole("button", { name: "답변 제출" }));

    expect(await screen.findByText(SESSION_MESSAGES.tooLong)).toBeInTheDocument();
    expect(screen.getByLabelText("답변")).toHaveAttribute("aria-invalid", "true");
    expect(requested).toBe(false);
  });

  it("[REQ-ITV-02] 건너뛰기는 빈 답변으로 보낸다", async () => {
    serve(interview());
    let body: unknown;
    server.use(
      http.post("*/api/interviews/5/answers", async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(
          { answerId: 1, questionId: 11, skipped: true, timedOut: false, submittedAt: "2026-12-05T00:01:00Z", interview: interview({ currentQuestion: question({ id: 13, seq: 2 }) }) },
          { status: 202 },
        );
      }),
    );
    render(<InterviewSession id={5} />);

    await userEvent.setup().click(await screen.findByRole("button", { name: "건너뛰기" }));

    await screen.findByText(/질문 2 \/ 3/);
    expect(body).toEqual({ questionId: 11, text: "" });
  });

  it("[REQ-ITV-04][REQ-ITV-06] 서버가 알려 준 남은 시간부터 타이머를 줄이고, 0이 되면 시간 초과 안내를 보여 주되 제출은 막지 않는다", async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    serve(interview({ currentQuestion: question({ remainingMillis: 65_000 }) }));
    render(<InterviewSession id={5} />);

    expect(await screen.findByLabelText("남은 시간")).toHaveTextContent("1:05");
    await act(async () => {
      await vi.advanceTimersByTimeAsync(66_000);
    });

    expect(screen.getByLabelText("남은 시간")).toHaveTextContent("0:00");
    expect(screen.getByText(SESSION_MESSAGES.timeOver)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "답변 제출" })).toBeEnabled();
  });

  it("[REQ-ITV-06] 다시 접속하면 마지막 질문(꼬리 질문)부터 이어서 보여 준다", async () => {
    serve(interview({ currentQuestion: question({ id: 20, seq: 2, followUpIndex: 2, text: "결과를 수치로 말해 주세요." }), answerCount: 4 }));
    render(<InterviewSession id={5} />);

    expect(await screen.findByRole("heading", { name: "결과를 수치로 말해 주세요." })).toBeInTheDocument();
    expect(screen.getByText(/질문 2 \/ 3/)).toBeInTheDocument();
    expect(screen.getByText("꼬리 질문 2")).toBeInTheDocument();
  });

  it("[REQ-LLM-04] 질문 생성에 실패하면 실패와 이용권 환불을 안내한다", async () => {
    serve(interview({ status: "FAILED", step: "ENDED", questionGenerationStatus: "FAILED", currentQuestion: null, refunded: true, expiresAt: null }));
    render(<InterviewSession id={5} />);

    expect(await screen.findByText(SESSION_MESSAGES.failed)).toBeInTheDocument();
    expect(screen.getByText(SESSION_MESSAGES.refunded)).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "다시 시작하기" })).toHaveAttribute("href", "/interviews/new");
    expect(screen.queryByRole("button", { name: "면접 포기" })).not.toBeInTheDocument();
  });

  it("[REQ-ITV-07] 마지막 질문에 답하면 완료 화면을 보여 준다", async () => {
    serve(interview());
    server.use(
      http.post("*/api/interviews/5/answers", () =>
        HttpResponse.json(
          {
            answerId: 9, questionId: 11, skipped: false, timedOut: false, submittedAt: "2026-12-05T00:10:00Z",
            interview: interview({ status: "COMPLETED", step: "ENDED", currentQuestion: null, answerCount: 9, expiresAt: null }),
          },
          { status: 202 },
        ),
      ),
    );
    render(<InterviewSession id={5} />);
    const user = userEvent.setup();

    await user.type(await screen.findByLabelText("답변"), "마지막 답변입니다");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));

    expect(await screen.findByText(SESSION_MESSAGES.completed)).toBeInTheDocument();
    expect(screen.getByText("제출한 답변 9개")).toBeInTheDocument();
    expect(screen.queryByLabelText("답변")).not.toBeInTheDocument();
  });

  it("[REQ-ITV-07][REQ-CRD-04] 포기하면 포기 안내와 환불 여부를 보여 준다", async () => {
    serve(interview());
    vi.spyOn(window, "confirm").mockReturnValue(true);
    server.use(
      http.post("*/api/interviews/5/abandon", () =>
        HttpResponse.json(interview({ status: "ABANDONED", step: "ENDED", currentQuestion: null, refunded: true, expiresAt: null })),
      ),
    );
    render(<InterviewSession id={5} />);

    await userEvent.setup().click(await screen.findByRole("button", { name: "면접 포기" }));

    expect(await screen.findByText(SESSION_MESSAGES.abandoned)).toBeInTheDocument();
    expect(screen.getByText(SESSION_MESSAGES.refunded)).toBeInTheDocument();
  });

  it("[REQ-ITV-06][REQ-CRD-04] 만료된 면접은 만료 안내와 환불하지 않은 이유를 보여 준다", async () => {
    serve(interview({ status: "EXPIRED", step: "ENDED", currentQuestion: null, answerCount: 2, expiresAt: null }));
    render(<InterviewSession id={5} />);

    expect(await screen.findByText(SESSION_MESSAGES.expired)).toBeInTheDocument();
    expect(screen.getByText(SESSION_MESSAGES.notRefunded)).toBeInTheDocument();
  });

  it("[REQ-JD-01] 목록에서 삭제한 공고도 면접 화면에서는 내용을 볼 수 있다", async () => {
    serve(interview({ jobPosting: { id: 2, rawText: "삭제한 공고 본문입니다.", jobRole: null, yearsOfExperience: null, deleted: true } }));
    render(<InterviewSession id={5} />);

    expect(await screen.findByText(/면접 공고 보기 \(목록에서 삭제한 공고\)/)).toBeInTheDocument();
    expect(screen.getByText("삭제한 공고 본문입니다.")).toBeInTheDocument();
  });

  it("[REQ-AUTH-03] 다른 사용자의 면접이면(404) 찾을 수 없다고 안내한다", async () => {
    server.use(http.get("*/api/interviews/5", () => problem(404, "NOT_FOUND")));
    render(<InterviewSession id={5} />);

    expect(await screen.findByRole("alert")).toHaveTextContent(SESSION_MESSAGES.notFound);
  });
});

describe("질문 실시간 표시", () => {
  const FOLLOW_UP = question({ id: 12, followUpIndex: 1, text: "그때 가장 먼저 무엇을 확인했나요?" });
  const PARTS = ["그때 가장 ", "먼저 무엇을", " 확인했나요?"];

  function serve(initial: InterviewView) {
    let current = initial;
    server.use(http.get("*/api/interviews/5", () => HttpResponse.json(current)));
    return { set: (next: InterviewView) => (current = next) };
  }

  const chunk = (index: number, questionId = FOLLOW_UP.id) => ({ questionId, index, total: PARTS.length, text: PARTS[index] });
  const stream = () => waitFor(() => FakeEventSource.latest(questionStreamPath(5)));
  const statusChanged = (source: FakeEventSource) =>
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "INTERVIEW", resourceId: 5, status: "IN_PROGRESS" }));

  /** 꼬리 질문을 만드는 중인 화면에서 시작한다 */
  async function generatingFollowUp() {
    const api = serve(interview({ step: "GENERATING_FOLLOW_UP", currentQuestion: null, answerCount: 1 }));
    render(<InterviewSession id={5} />);
    await screen.findByText(SESSION_MESSAGES.generatingFollowUp);
    return { api, source: await stream(), events: await subscribed() };
  }

  it("[REQ-RT-01] 진행 중인 면접은 질문 스트림에 연결하고, 만들어진 꼬리 질문을 조각이 오는 대로 늘려 보여 준다", async () => {
    const { api, source, events } = await generatingFollowUp();
    expect(source.withCredentials).toBe(true);

    act(() => source.emit(QUESTION_CHUNK, chunk(0)));
    expect(await screen.findByLabelText("받고 있는 질문")).toHaveTextContent(/^그때 가장$/);
    act(() => source.emit(QUESTION_CHUNK, chunk(1)));
    expect(screen.getByLabelText("받고 있는 질문")).toHaveTextContent("그때 가장 먼저 무엇을");

    api.set(interview({ currentQuestion: FOLLOW_UP, answerCount: 1 }));
    statusChanged(events);
    const heading = await screen.findByRole("heading", { name: "그때 가장 먼저 무엇을" });
    expect(heading).toHaveAttribute("aria-busy", "true");
    act(() => source.emit(QUESTION_CHUNK, chunk(2)));

    expect(await screen.findByRole("heading", { name: FOLLOW_UP.text })).toHaveAttribute("aria-busy", "false");
    expect(screen.queryByLabelText("받고 있는 질문")).not.toBeInTheDocument();
  });

  it("[REQ-RT-02] 다시 연결해 완성본을 받으면 전체 질문을 한 번만 보여 주고, 다시 온 조각을 두 번 붙이지 않는다", async () => {
    const { api, source, events } = await generatingFollowUp();
    act(() => source.emit(QUESTION_CHUNK, chunk(0)));
    act(() => source.emit(QUESTION_CHUNK, chunk(0))); // 같은 조각이 다시 온다
    expect(await screen.findByLabelText("받고 있는 질문")).toHaveTextContent(/^그때 가장$/);
    api.set(interview({ currentQuestion: FOLLOW_UP, answerCount: 1 }));
    statusChanged(events);
    await screen.findByRole("heading", { name: "그때 가장" });

    act(() => source.open()); // 다시 연결
    act(() => source.emit(QUESTION_SNAPSHOT, { questionId: FOLLOW_UP.id, text: FOLLOW_UP.text }));
    act(() => source.emit(QUESTION_CHUNK, chunk(1))); // 끊기기 전에 보낸 조각이 늦게 온다

    expect(await screen.findByRole("heading", { name: FOLLOW_UP.text })).toBeInTheDocument();
    expect(screen.getAllByText(FOLLOW_UP.text)).toHaveLength(1);
  });

  it("[REQ-RT-03] 스트림이 중간에 끊기면 덜 받은 텍스트를 남기지 않고 조회한 전체 질문을 보여 준다", async () => {
    const { api, source, events } = await generatingFollowUp();
    act(() => source.emit(QUESTION_CHUNK, chunk(0)));
    await screen.findByLabelText("받고 있는 질문");

    act(() => source.fail());

    expect(screen.queryByLabelText("받고 있는 질문")).not.toBeInTheDocument();
    expect(screen.getByText(SESSION_MESSAGES.generatingFollowUp)).toBeInTheDocument();
    api.set(interview({ currentQuestion: FOLLOW_UP, answerCount: 1 }));
    statusChanged(events);
    expect(await screen.findByRole("heading", { name: FOLLOW_UP.text })).toHaveAttribute("aria-busy", "false");
  });

  it("[REQ-RT-01] 조회로 이미 다 보인 질문은 조각이 늦게 와도 글자가 줄어들지 않는다", async () => {
    serve(interview({ currentQuestion: FOLLOW_UP, answerCount: 1 }));
    render(<InterviewSession id={5} />);
    await screen.findByRole("heading", { name: FOLLOW_UP.text });
    const source = await stream();

    act(() => source.emit(QUESTION_CHUNK, chunk(0)));

    expect(screen.getByRole("heading", { name: FOLLOW_UP.text })).toBeInTheDocument();
  });

  it("[REQ-RT-01] 끝난 면접은 질문 스트림에 연결하지 않는다", async () => {
    serve(interview({ status: "COMPLETED", step: "ENDED", currentQuestion: null, answerCount: 3 }));
    render(<InterviewSession id={5} />);
    await screen.findByText(SESSION_MESSAGES.completed);

    expect(FakeEventSource.instances.some((s) => s.url === questionStreamPath(5))).toBe(false);
  });
});
