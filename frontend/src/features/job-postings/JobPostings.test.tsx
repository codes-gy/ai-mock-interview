import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { STATUS_CHANGED } from "@/lib/events";
import { FakeEventSource } from "@/test/fake-event-source";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import type { JobPostingDetail as Detail, JobPostingSummary } from "./api";
import { DETAIL_MESSAGES, JobPostingDetail } from "./JobPostingDetail";
import { JobPostingForm } from "./JobPostingForm";
import { JobPostingList } from "./JobPostingList";
import { FALLBACK_POLL_MS } from "./useJobPosting";
import { JOB_POSTING_MESSAGES } from "./validation";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, useParams: () => ({ id: "7" }) }));

const loggedIn = () => http.get("*/api/me", () => HttpResponse.json(TEST_ME));

const COMPETENCIES = [
  { id: 1, name: "문제 해결", description: "모호한 문제를 구조화하는 능력", weight: 40 },
  { id: 2, name: "협업과 소통", description: "다른 직군과 의견을 조율하는 능력", weight: 30 },
  { id: 3, name: "기술 깊이", description: "트레이드오프를 설명하는 능력", weight: 30 },
];

function detail(overrides: Partial<Detail> = {}): Detail {
  return {
    id: 7,
    sourceUrl: "https://jobs.example.com/postings/7",
    rawText: "백엔드 개발자를 찾습니다. ".repeat(10),
    jobRole: "백엔드 개발자",
    yearsOfExperience: 3,
    analysisStatus: "PENDING",
    competencies: [],
    createdAt: "2026-12-05T00:00:00Z",
    analyzedAt: null,
    injectionWarning: { blockedCount: 0 },
    ...overrides,
  };
}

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

describe("공고 목록", () => {
  it("[REQ-JD-01] 등록한 공고가 없으면 빈 상태 안내와 등록 링크를 보여 준다", async () => {
    server.use(http.get("*/api/job-postings", () => HttpResponse.json([])));
    render(<JobPostingList />);

    expect(await screen.findByText("아직 등록한 공고가 없습니다.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "공고 등록" })).toHaveAttribute("href", "/job-postings/new");
  });

  it("[REQ-JD-01] 저장한 공고를 상태와 함께 목록으로 보여 준다", async () => {
    const items: JobPostingSummary[] = [
      { id: 2, excerpt: "데이터 엔지니어 채용", jobRole: null, yearsOfExperience: null, analysisStatus: "PENDING", competencyCount: 0, createdAt: "2026-12-05T00:01:00Z" },
      { id: 1, excerpt: "백엔드 개발자 채용", jobRole: "백엔드", yearsOfExperience: 3, analysisStatus: "DONE", competencyCount: 4, createdAt: "2026-12-05T00:00:00Z" },
    ];
    server.use(http.get("*/api/job-postings", () => HttpResponse.json(items)));
    render(<JobPostingList />);

    const list = await screen.findByRole("list", { name: "공고 목록" });
    const rows = within(list).getAllByRole("link");
    expect(rows[0]).toHaveAttribute("href", "/job-postings/2");
    expect(rows[0]).toHaveTextContent("분석 중");
    expect(rows[1]).toHaveTextContent("분석 완료");
    expect(rows[1]).toHaveTextContent("역량 4개");
    expect(rows[1]).toHaveTextContent("3년차");
  });

  it("[REQ-JD-01] 목록을 불러오지 못하면 오류를 보여 준다", async () => {
    server.use(http.get("*/api/job-postings", () => problem(500, "INTERNAL_ERROR")));
    render(<JobPostingList />);

    expect(await screen.findByRole("alert")).toHaveTextContent("일시적인 오류가 발생했습니다.");
  });
});

describe("공고 등록", () => {
  const URL = "https://jobs.example.com/postings/1";
  const accepted = () => HttpResponse.json({ id: 7, analysisStatus: "PENDING", injectionWarning: { blockedCount: 0 } }, { status: 202 });

  async function typeUrl(value: string) {
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("공고 주소"), value);
    return user;
  }

  it("[REQ-JD-01] 처음에는 공고 주소만 받고 본문 입력 칸은 보이지 않는다", async () => {
    render(<JobPostingForm />);

    expect(await screen.findByLabelText("공고 주소")).toHaveAttribute("type", "url");
    expect(screen.queryByLabelText("공고 본문")).not.toBeInTheDocument();
  });

  it("[REQ-JD-01] 주소가 비었거나 http, https 주소가 아니면 서버에 보내지 않고 안내한다", async () => {
    let requested = false;
    server.use(http.post("*/api/job-postings", () => ((requested = true), accepted())));
    render(<JobPostingForm />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "공고 읽고 역량 분석" }));
    expect(await screen.findByText(JOB_POSTING_MESSAGES.urlRequired)).toBeInTheDocument();

    await user.type(screen.getByLabelText("공고 주소"), "jobs.example.com/postings/1");
    await user.click(screen.getByRole("button", { name: "공고 읽고 역량 분석" }));
    expect(await screen.findByText(JOB_POSTING_MESSAGES.urlFormat)).toBeInTheDocument();
    expect(screen.getByLabelText("공고 주소")).toHaveAttribute("aria-invalid", "true");
    expect(requested).toBe(false);
  });

  it("[REQ-JD-01][REQ-JD-04] 주소와 직무, 연차만 보내고(본문 없음) 상세 화면으로 이동한다", async () => {
    let body: unknown;
    server.use(
      http.post("*/api/job-postings", async ({ request }) => {
        body = await request.json();
        return accepted();
      }),
    );
    render(<JobPostingForm />);

    const user = await typeUrl(URL);
    await user.type(screen.getByLabelText("지원 직무 (선택)"), "백엔드 개발자");
    await user.type(screen.getByLabelText("연차 (선택)"), "3");
    await user.click(screen.getByRole("button", { name: "공고 읽고 역량 분석" }));

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/job-postings/7"));
    expect(body).toEqual({ url: URL, rawText: null, jobRole: "백엔드 개발자", yearsOfExperience: 3 });
  });

  it("[REQ-JD-01] 페이지를 읽지 못하면 이유를 보여 주고, 그때만 본문 붙여 넣기 칸을 열어 주소와 본문을 함께 보낸다", async () => {
    const bodies: unknown[] = [];
    server.use(
      http.post("*/api/job-postings", async ({ request }) => {
        const body = (await request.json()) as { rawText: string | null };
        bodies.push(body);
        return body.rawText === null
          ? HttpResponse.json(
              { type: "about:blank", title: "공고 페이지를 읽지 못했습니다", status: 422, code: "JOB_POSTING_FETCH_FAILED", detail: "공고 페이지가 오류로 응답했습니다(HTTP 403)" },
              { status: 422 },
            )
          : accepted();
      }),
    );
    render(<JobPostingForm />);

    const user = await typeUrl(URL);
    await user.click(screen.getByRole("button", { name: "공고 읽고 역량 분석" }));

    const notice = await screen.findByRole("alert");
    expect(notice).toHaveTextContent("공고 페이지가 오류로 응답했습니다(HTTP 403)");
    expect(notice).toHaveTextContent(JOB_POSTING_MESSAGES.fetchFallback);
    const textarea = screen.getByLabelText("공고 본문");
    expect(router.push).not.toHaveBeenCalled();

    await user.click(textarea);
    await user.paste("가".repeat(50));
    expect(screen.getByText("50자")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "붙여 넣은 본문으로 등록" }));

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/job-postings/7"));
    expect(bodies[1]).toEqual({ url: URL, rawText: "가".repeat(50), jobRole: null, yearsOfExperience: null });
  });

  it("[REQ-JD-01] 붙여 넣은 본문도 길이 규칙(50자 이상 10,000자 이하)을 지켜야 보낸다", async () => {
    let calls = 0;
    server.use(
      http.post("*/api/job-postings", () => {
        calls += 1;
        return problem(422, "JOB_POSTING_FETCH_FAILED");
      }),
    );
    render(<JobPostingForm />);

    const user = await typeUrl(URL);
    await user.click(screen.getByRole("button", { name: "공고 읽고 역량 분석" }));
    await user.click(await screen.findByLabelText("공고 본문"));
    await user.paste("가".repeat(49));
    await user.click(screen.getByRole("button", { name: "붙여 넣은 본문으로 등록" }));

    expect(await screen.findByText(JOB_POSTING_MESSAGES.textLength)).toBeInTheDocument();
    expect(calls).toBe(1);
  });

  it("[REQ-JD-01] 주소를 고치면 본문 칸을 닫고 새 주소를 다시 읽는다", async () => {
    server.use(http.post("*/api/job-postings", () => problem(422, "JOB_POSTING_FETCH_FAILED")));
    render(<JobPostingForm />);

    const user = await typeUrl(URL);
    await user.click(screen.getByRole("button", { name: "공고 읽고 역량 분석" }));
    expect(await screen.findByLabelText("공고 본문")).toBeInTheDocument();

    await user.type(screen.getByLabelText("공고 주소"), "2");

    expect(screen.queryByLabelText("공고 본문")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "공고 읽고 역량 분석" })).toBeInTheDocument();
  });

  it("[REQ-JD-01] 서버가 400을 돌려주면 입력을 다시 확인하라고 알려 준다", async () => {
    server.use(http.post("*/api/job-postings", () => problem(400, "VALIDATION_FAILED")));
    render(<JobPostingForm />);

    const user = await typeUrl(URL);
    await user.click(screen.getByRole("button", { name: "공고 읽고 역량 분석" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("입력한 내용을 다시 확인해 주세요.");
    expect(screen.queryByLabelText("공고 본문")).not.toBeInTheDocument();
    expect(router.push).not.toHaveBeenCalled();
  });
});

describe("공고 상세", () => {
  /** 조회 API가 돌려줄 상태를 테스트 중에 바꿀 수 있게 한다 */
  function serve(initial: Detail) {
    let current = initial;
    let calls = 0;
    server.use(
      http.get("*/api/job-postings/7", () => {
        calls += 1;
        return HttpResponse.json(current);
      }),
    );
    return {
      set: (next: Detail) => (current = next),
      calls: () => calls,
    };
  }

  /**
   * SSE 구독이 시작될 때까지 기다린다. 구독과 해제는 effect에서 일어나므로 화면 문구가 보인 직후에는
   * 아직 실행되지 않았을 수 있다 (Issue #38). 문구 확인만으로 구독을 가정하지 않는다.
   */
  const subscribed = () => waitFor(() => FakeEventSource.latest());

  it("[REQ-JD-02] 분석 중이면 안내를 보여 주고 SSE로 완료 이벤트가 오면 역량을 보여 준다", async () => {
    const api = serve(detail());
    render(<JobPostingDetail id={7} />);

    expect(await screen.findByText(DETAIL_MESSAGES.pending)).toBeInTheDocument();
    const source = await subscribed();
    expect(source.url).toBe("/api/events");
    expect(source.withCredentials).toBe(true);

    api.set(detail({ analysisStatus: "DONE", competencies: COMPETENCIES }));
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "JOB_POSTING", resourceId: 7, status: "DONE" }));

    const list = await screen.findByRole("list", { name: "요구 역량" });
    expect(within(list).getAllByRole("listitem")).toHaveLength(3);
    expect(list).toHaveTextContent("문제 해결");
    expect(list).toHaveTextContent("중요도 40");
    expect(screen.queryByText(DETAIL_MESSAGES.pending)).not.toBeInTheDocument();
    await waitFor(() => expect(source.closed).toBe(true)); // 끝나면 스트림을 닫는다
  });

  it("[REQ-JD-01] 상세 화면에 원문 공고 링크(새 탭)와 서버가 읽어 온 본문을 함께 보여 준다", async () => {
    serve(detail({ analysisStatus: "DONE", competencies: COMPETENCIES }));
    render(<JobPostingDetail id={7} />);

    const source = await screen.findByRole("link", { name: /원문 공고 열기/ });
    expect(source).toHaveAttribute("href", "https://jobs.example.com/postings/7");
    expect(source).toHaveAttribute("target", "_blank");
    expect(source).toHaveAttribute("rel", expect.stringContaining("noopener"));
    expect(screen.getByText("jobs.example.com")).toBeInTheDocument();
    expect(screen.getByText("읽어 온 공고 본문")).toBeInTheDocument();
    expect(screen.getByText(/백엔드 개발자를 찾습니다\./)).toBeInTheDocument();
  });

  it("[REQ-JD-01] 주소 없이 본문으로 등록한 예전 공고는 원문 링크 없이 본문만 보여 준다", async () => {
    serve(detail({ analysisStatus: "DONE", competencies: COMPETENCIES, sourceUrl: null }));
    render(<JobPostingDetail id={7} />);

    expect(await screen.findByText("공고 본문")).toBeInTheDocument();
    expect(screen.queryByRole("link", { name: /원문 공고 열기/ })).not.toBeInTheDocument();
  });

  it("[REQ-INJ-02] 공고 본문에서 지시문처럼 보이는 문장을 뺐으면 상세 화면에 경고를 보여 준다", async () => {
    serve(detail({ analysisStatus: "DONE", competencies: COMPETENCIES, injectionWarning: { blockedCount: 2 } }));
    render(<JobPostingDetail id={7} />);

    const warning = await screen.findByRole("status", { name: "인젝션 경고" });
    expect(warning).toHaveTextContent("공고에서 2개 문장을 AI 분석에서 제외했습니다.");
    expect(screen.getByRole("list", { name: "요구 역량" })).toBeInTheDocument();
  });

  it("[REQ-INJ-02] 뺀 문장이 없으면 경고를 보여 주지 않는다", async () => {
    serve(detail({ analysisStatus: "DONE", competencies: COMPETENCIES }));
    render(<JobPostingDetail id={7} />);

    expect(await screen.findByRole("list", { name: "요구 역량" })).toBeInTheDocument();
    expect(screen.queryByRole("status", { name: "인젝션 경고" })).not.toBeInTheDocument();
  });

  it("[REQ-JD-02] 다른 공고의 이벤트에는 다시 조회하지 않는다", async () => {
    const api = serve(detail());
    render(<JobPostingDetail id={7} />);
    await screen.findByText(DETAIL_MESSAGES.pending);
    const source = await subscribed();
    const before = api.calls();

    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "JOB_POSTING", resourceId: 99, status: "DONE" }));
    await new Promise((r) => setTimeout(r, 20));

    expect(api.calls()).toBe(before);
  });

  it("[REQ-JD-02] SSE 연결이 실패하면 조회 API를 주기적으로 불러 완료를 확인한다", async () => {
    const api = serve(detail());
    render(<JobPostingDetail id={7} />);
    await screen.findByText(DETAIL_MESSAGES.pending);

    const source = await subscribed();
    vi.useFakeTimers({ shouldAdvanceTime: true });
    act(() => source.fail());
    api.set(detail({ analysisStatus: "DONE", competencies: COMPETENCIES }));
    await act(async () => {
      await vi.advanceTimersByTimeAsync(FALLBACK_POLL_MS + 10);
    });

    expect(await screen.findByRole("list", { name: "요구 역량" })).toBeInTheDocument();
  });

  it("[REQ-JD-02] SSE에 연결되면 그 사이 끝난 분석을 놓치지 않도록 다시 조회한다", async () => {
    const api = serve(detail());
    render(<JobPostingDetail id={7} />);
    await screen.findByText(DETAIL_MESSAGES.pending);

    const source = await subscribed();
    api.set(detail({ analysisStatus: "DONE", competencies: COMPETENCIES }));
    act(() => source.open());

    expect(await screen.findByRole("list", { name: "요구 역량" })).toBeInTheDocument();
  });

  it("[REQ-JD-02] 분석에 실패하면 안내와 다시 분석 버튼을 보여 주고, 누르면 분석 중으로 바뀐다", async () => {
    serve(detail({ analysisStatus: "FAILED" }));
    let retried = false;
    server.use(
      http.post("*/api/job-postings/7/analysis", () => {
        retried = true;
        return HttpResponse.json({ id: 7, analysisStatus: "PENDING", injectionWarning: { blockedCount: 0 } }, { status: 202 });
      }),
    );
    render(<JobPostingDetail id={7} />);

    expect(await screen.findByText(DETAIL_MESSAGES.failed)).toBeInTheDocument();
    await userEvent.setup().click(screen.getByRole("button", { name: "다시 분석" }));

    expect(await screen.findByText(DETAIL_MESSAGES.pending)).toBeInTheDocument();
    expect(retried).toBe(true);
  });

  it("[REQ-AUTH-03] 없거나 남의 공고면 찾을 수 없다고 보여 준다", async () => {
    server.use(http.get("*/api/job-postings/7", () => problem(404, "NOT_FOUND")));
    render(<JobPostingDetail id={7} />);

    expect(await screen.findByRole("alert")).toHaveTextContent(DETAIL_MESSAGES.notFound);
  });
});
