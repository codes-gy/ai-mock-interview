import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { JobPostingSummary } from "@/features/job-postings/api";
import { InterviewStartForm } from "@/features/interviews/InterviewStartForm";
import { STATUS_CHANGED } from "@/lib/events";
import { FakeEventSource } from "@/test/fake-event-source";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { buildResumeForm, type GapAnalysis, type ResumeDetail, type ResumeSummary } from "./api";
import { RESUME_DETAIL_MESSAGES, ResumeDetailView } from "./ResumeDetail";
import { RESUME_FORM_MESSAGES, ResumeForm } from "./ResumeForm";
import { ResumeList } from "./ResumeList";
import { MAX_FILE_BYTES, RESUME_MESSAGES } from "./validation";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, useParams: () => ({ id: "9" }) }));

const SUMMARIES: ResumeSummary[] = [
  { id: 9, title: "백엔드 이력서", sourceType: "PDF", analysisStatus: "DONE", experienceCount: 3, createdAt: "2026-12-05T00:01:00Z" },
  { id: 8, title: "붙여 넣은 이력서", sourceType: "TEXT", analysisStatus: "PENDING", experienceCount: 0, createdAt: "2026-12-05T00:00:00Z" },
];

const POSTINGS: JobPostingSummary[] = [
  { id: 2, excerpt: "백엔드 개발자 채용", jobRole: "백엔드", yearsOfExperience: 3, analysisStatus: "DONE", competencyCount: 3, createdAt: "2026-12-05T00:01:00Z" },
];

function detail(overrides: Partial<ResumeDetail> = {}): ResumeDetail {
  return {
    id: 9,
    title: "백엔드 이력서",
    sourceType: "TEXT",
    fileName: null,
    maskedText: "이름: [이름]\n연락처 [전화번호]\n결제 시스템 개편",
    analysisStatus: "DONE",
    experiences: [{ id: 1, title: "결제 시스템 개편", description: "응답 지연을 줄였다" }],
    createdAt: "2026-12-05T00:00:00Z",
    analyzedAt: "2026-12-05T00:00:05Z",
    injectionWarning: { blockedCount: 0 },
    originalAvailable: false,
    originalPurgedAt: null,
    ...overrides,
  };
}

const GAP_DONE: GapAnalysis = {
  resumeId: 9,
  jobPostingId: 2,
  status: "DONE",
  competencies: [
    { competencyId: 1, competencyName: "문제 해결", hasEvidence: true, evidence: "결제 시스템 개편에서 보여 준 경험" },
    { competencyId: 2, competencyName: "협업과 소통", hasEvidence: false, evidence: "" },
  ],
  gapCompetencies: ["협업과 소통"],
  analyzedAt: "2026-12-05T00:01:00Z",
};

beforeEach(() => {
  router.replace.mockReset();
  router.push.mockReset();
  FakeEventSource.install();
  server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("이력서 목록", () => {
  it("[REQ-RES-01] 이력서를 상태와 함께 목록으로 보여 준다", async () => {
    server.use(http.get("*/api/resumes", () => HttpResponse.json(SUMMARIES)));
    render(<ResumeList />);

    const rows = within(await screen.findByRole("list", { name: "이력서 목록" })).getAllByRole("link");
    expect(rows[0]).toHaveAttribute("href", "/resumes/9");
    expect(rows[0]).toHaveTextContent("백엔드 이력서");
    expect(rows[0]).toHaveTextContent("경험 3개");
    expect(rows[1]).toHaveTextContent("분석 중");
  });

  it("[REQ-RES-01] 이력서가 없으면 빈 상태 안내와 등록 링크를 보여 준다", async () => {
    render(<ResumeList />);

    expect(await screen.findByText("아직 등록한 이력서가 없습니다.")).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "이력서 등록" })).toHaveAttribute("href", "/resumes/new");
  });
});

describe("이력서 등록", () => {
  /** 실제로 [size]바이트인 파일 (크기를 속이면 업로드 본문이 깨진다) */
  function pdf(size: number, name = "resume.pdf", type = "application/pdf") {
    const bytes = new Uint8Array(size);
    bytes.set(new TextEncoder().encode("%PDF-1.7").subarray(0, size));
    return new File([bytes], name, { type });
  }

  it("[REQ-RES-01] 이력서는 PDF로만 등록한다. 글을 붙여 넣는 칸과 방식 선택이 없고, 파일 없이 등록하면 막는다", async () => {
    let requested = false;
    server.use(
      http.post("*/api/resumes", () => {
        requested = true;
        return HttpResponse.json({ id: 9, analysisStatus: "PENDING", injectionWarning: { blockedCount: 0 } }, { status: 202 });
      }),
    );
    render(<ResumeForm />);
    const user = userEvent.setup();

    expect(await screen.findByLabelText("이력서 PDF")).toBeInTheDocument();
    expect(screen.queryByLabelText("이력서 텍스트")).not.toBeInTheDocument();
    expect(screen.queryByRole("radio", { name: "텍스트 붙여 넣기" })).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "등록하고 경험 추출" }));

    expect(await screen.findByText(RESUME_MESSAGES.fileRequired)).toBeInTheDocument();
    expect(requested).toBe(false);
  });

  it("[REQ-RES-01] 업로드 양식에는 PDF와 제목만 담는다", () => {
    const file = pdf(16);
    const blankTitle = buildResumeForm({ file, title: "  " });
    expect(blankTitle.get("file")).toBe(file);
    expect(blankTitle.get("text")).toBeNull();
    expect(blankTitle.get("title")).toBeNull();

    expect(buildResumeForm({ file, title: " 내 이력서 " }).get("title")).toBe("내 이력서");
  });

  it("[REQ-RES-05] 공용 데모 계정으로 올리면 다른 사람도 원본을 볼 수 있다고 미리 알린다", async () => {
    server.use(http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, isDemo: true })));
    render(<ResumeForm />);

    expect(await screen.findByRole("note", { name: "공용 계정 안내" })).toHaveTextContent(RESUME_FORM_MESSAGES.demoShared);
  });

  it("[REQ-RES-05] 내 계정에는 공용 계정 안내를 보이지 않는다", async () => {
    render(<ResumeForm />);
    await screen.findByLabelText("이력서 PDF");

    expect(screen.queryByRole("note", { name: "공용 계정 안내" })).not.toBeInTheDocument();
  });

  it("[REQ-RES-01] PDF를 골라 등록하면 multipart로 보내고 상세 화면으로 간다", async () => {
    // jsdom의 File 본문은 MSW(Node fetch)가 읽지 못하므로 이 요청만 fetch를 대신 받는다. 양식 내용은 위 테스트가 검증한다
    const original = globalThis.fetch;
    let contentType: string | null = null;
    vi.stubGlobal("fetch", async (input: RequestInfo | URL, init?: RequestInit) => {
      const request = input instanceof Request ? input : new Request(input, init);
      if (request.method === "POST" && new URL(request.url).pathname === "/api/resumes") {
        contentType = request.headers.get("content-type");
        return Response.json({ id: 9, analysisStatus: "PENDING", injectionWarning: { blockedCount: 0 } }, { status: 202 });
      }
      return original(input, init);
    });
    render(<ResumeForm />);
    const user = userEvent.setup();

    await user.upload(await screen.findByLabelText("이력서 PDF"), pdf(1024));
    await user.click(screen.getByRole("button", { name: "등록하고 경험 추출" }));

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/resumes/9"));
    expect(contentType).toMatch(/^multipart\/form-data/);
  });

  it.each([
    [MAX_FILE_BYTES, true],
    [MAX_FILE_BYTES + 1, false],
  ])("[REQ-RES-01] 경계 PDF %s바이트는 허용 %s", async (size, allowed) => {
    let requested = false;
    server.use(
      http.post("*/api/resumes", () => {
        requested = true;
        return HttpResponse.json({ id: 9, analysisStatus: "PENDING", injectionWarning: { blockedCount: 0 } }, { status: 202 });
      }),
    );
    render(<ResumeForm />);
    const user = userEvent.setup();

    await user.upload(await screen.findByLabelText("이력서 PDF"), pdf(size));
    await user.click(screen.getByRole("button", { name: "등록하고 경험 추출" }));

    if (allowed) {
      await vi.waitFor(() => expect(requested).toBe(true));
    } else {
      expect(await screen.findByText(RESUME_MESSAGES.fileSize)).toBeInTheDocument();
      expect(requested).toBe(false);
    }
  });

  it("[REQ-RES-01] PDF가 아닌 파일은 보내기 전에 막는다", async () => {
    render(<ResumeForm />);
    const user = userEvent.setup({ applyAccept: false });

    await user.upload(await screen.findByLabelText("이력서 PDF"), pdf(100, "resume.docx", "application/msword"));
    await user.click(screen.getByRole("button", { name: "등록하고 경험 추출" }));
    expect(await screen.findByText(RESUME_MESSAGES.fileType)).toBeInTheDocument();
  });

  it("[REQ-RES-01] 텍스트를 추출할 수 없는 PDF는 서버의 안내를 그대로 보여 준다", async () => {
    server.use(
      http.post("*/api/resumes", () => problem(400, "VALIDATION_FAILED", "텍스트를 추출할 수 없는 PDF입니다(이미지로 스캔한 파일 등)")),
    );
    render(<ResumeForm />);
    const user = userEvent.setup();

    await user.upload(await screen.findByLabelText("이력서 PDF"), pdf(2048));
    await user.click(screen.getByRole("button", { name: "등록하고 경험 추출" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("텍스트를 추출할 수 없는 PDF입니다");
  });
});

describe("이력서 원본 보기", () => {
  function serveDetail(d: ResumeDetail) {
    server.use(
      http.get("*/api/resumes/9", () => HttpResponse.json(d)),
      http.get("*/api/job-postings", () => HttpResponse.json(POSTINGS)),
      http.get("*/api/resumes/9/gap-analyses/2", () => problem(404, "NOT_FOUND")),
    );
  }

  it("[REQ-RES-05] PDF로 올린 이력서는 원본을 화면 안에 그대로 보여 주고, 새 탭에서 열기와 내려받기를 준다", async () => {
    serveDetail(detail({ sourceType: "PDF", fileName: "내 이력서.pdf", originalAvailable: true }));
    render(<ResumeDetailView id={9} />);

    const viewer = await screen.findByTitle("이력서 원본 PDF");
    expect(viewer).toHaveAttribute("src", "/api/resumes/9/original");
    expect(screen.getByRole("link", { name: "새 탭에서 열기" })).toHaveAttribute("href", "/api/resumes/9/original");
    expect(screen.getByRole("link", { name: "새 탭에서 열기" })).toHaveAttribute("target", "_blank");
    const download = screen.getByRole("link", { name: "내려받기" });
    expect(download).toHaveAttribute("href", "/api/resumes/9/original");
    expect(download).toHaveAttribute("download", "내 이력서.pdf");
  });

  it("[REQ-RES-05][REQ-RET-01] 보관 기간이 지나 원본을 지웠으면 원본 대신 안내를 보여 준다", async () => {
    serveDetail(detail({ sourceType: "PDF", fileName: "내 이력서.pdf", originalAvailable: false, originalPurgedAt: "2027-01-04T00:00:00Z" }));
    render(<ResumeDetailView id={9} />);

    expect(await screen.findByText(RESUME_DETAIL_MESSAGES.originalPurged)).toBeInTheDocument();
    expect(screen.queryByTitle("이력서 원본 PDF")).not.toBeInTheDocument();
    expect(screen.queryByRole("link", { name: "내려받기" })).not.toBeInTheDocument();
  });

  it("[REQ-RES-05] 예전에 글로 올린 이력서는 원본 보기를 보이지 않는다", async () => {
    serveDetail(detail({ sourceType: "TEXT", originalAvailable: false }));
    render(<ResumeDetailView id={9} />);

    await screen.findByLabelText("마스킹된 이력서");
    expect(screen.queryByTitle("이력서 원본 PDF")).not.toBeInTheDocument();
    expect(screen.queryByText(RESUME_DETAIL_MESSAGES.originalPurged)).not.toBeInTheDocument();
  });
});

describe("이력서 상세", () => {
  function serve(initial: ResumeDetail) {
    let current = initial;
    server.use(
      http.get("*/api/resumes/9", () => HttpResponse.json(current)),
      http.get("*/api/job-postings", () => HttpResponse.json(POSTINGS)),
      http.get("*/api/resumes/9/gap-analyses/2", () => problem(404, "NOT_FOUND")),
    );
    return { set: (next: ResumeDetail) => (current = next) };
  }

  it("[REQ-RES-01][REQ-PII-07] 마스킹된 본문을 보여 주고 원문은 보여 주지 않는다", async () => {
    serve(detail());
    render(<ResumeDetailView id={9} />);

    const body = await screen.findByLabelText("마스킹된 이력서");
    expect(body).toHaveTextContent("[전화번호]");
    expect(screen.getByRole("list", { name: "추출한 경험" })).toHaveTextContent("결제 시스템 개편");
  });

  it("[REQ-RES-02] 경험 추출 중이면 안내를 보여 주고 SSE로 완료 이벤트가 오면 경험을 보여 준다", async () => {
    const api = serve(detail({ analysisStatus: "PENDING", experiences: [] }));
    render(<ResumeDetailView id={9} />);

    expect(await screen.findByText("이력서에서 경험을 뽑고 있습니다. 잠시만 기다려 주세요.")).toBeInTheDocument();
    const source = await waitFor(() => FakeEventSource.latest());
    api.set(detail());
    act(() => source.emit(STATUS_CHANGED, { type: STATUS_CHANGED, resourceType: "RESUME", resourceId: 9, status: "DONE" }));

    expect(await screen.findByRole("list", { name: "추출한 경험" })).toHaveTextContent("결제 시스템 개편");
  });

  it("[REQ-RES-02] 경험을 하나도 찾지 못했으면 안내를 보여 주고 공고 기반 질문으로 진행된다고 알린다", async () => {
    serve(detail({ experiences: [] }));
    render(<ResumeDetailView id={9} />);

    expect(await screen.findByText(RESUME_DETAIL_MESSAGES.noExperience)).toBeInTheDocument();
    expect(screen.queryByRole("list", { name: "추출한 경험" })).not.toBeInTheDocument();
  });

  it("[REQ-INJ-02] 이력서에서 지시문처럼 보이는 문장을 뺐으면 경고를 보여 준다", async () => {
    serve(detail({ injectionWarning: { blockedCount: 1 } }));
    render(<ResumeDetailView id={9} />);

    expect(await screen.findByRole("status", { name: "인젝션 경고" })).toHaveTextContent("이력서에서 1개 문장을 AI 분석에서 제외했습니다.");
  });

  it("[REQ-RES-03] 공고를 골라 부족 역량을 분석하면 역량별 근거와 부족 역량을 보여 준다", async () => {
    serve(detail());
    let requested: unknown;
    server.use(
      http.post("*/api/resumes/9/gap-analyses", async ({ request }) => {
        requested = await request.json();
        return HttpResponse.json(GAP_DONE, { status: 202 });
      }),
    );
    render(<ResumeDetailView id={9} />);
    const user = userEvent.setup();

    await user.selectOptions(await screen.findByLabelText("비교할 공고"), "2");
    await user.click(screen.getByRole("button", { name: "부족 역량 분석" }));

    const list = await screen.findByRole("list", { name: "공고 역량별 근거" });
    const items = within(list).getAllByRole("listitem");
    expect(items[0]).toHaveTextContent("문제 해결");
    expect(items[0]).toHaveTextContent("근거 있음");
    expect(items[1]).toHaveTextContent("협업과 소통");
    expect(items[1]).toHaveTextContent("부족 역량");
    expect(requested).toEqual({ jobPostingId: 2 });
  });
});

describe("면접 시작의 이력서 선택", () => {
  it("[REQ-ITV-01][REQ-RES-04] 경험 추출이 끝난 이력서를 고르면 이력서와 함께 시작한다", async () => {
    let body: unknown;
    server.use(
      http.get("*/api/job-postings", () => HttpResponse.json(POSTINGS)),
      http.get("*/api/resumes", () => HttpResponse.json(SUMMARIES)),
      http.post("*/api/interviews", async ({ request }) => {
        body = await request.json();
        return HttpResponse.json({ id: 5, status: "IN_PROGRESS", questionGenerationStatus: "PENDING" }, { status: 202 });
      }),
    );
    render(<InterviewStartForm />);
    const user = userEvent.setup();

    const select = await screen.findByLabelText("이력서 (선택)");
    expect(within(select).getAllByRole("option").map((o) => o.textContent)).toEqual(["이력서 없이", "백엔드 이력서"]);
    await user.selectOptions(select, "9");
    await user.clear(screen.getByLabelText("질문 수"));
    await user.type(screen.getByLabelText("질문 수"), "3");
    await user.click(screen.getByRole("button", { name: "면접 시작" }));

    await vi.waitFor(() => expect(router.push).toHaveBeenCalledWith("/interviews/5"));
    expect(body).toEqual({ jobPostingId: 2, questionCount: 3, resumeId: 9 });
  });
});
