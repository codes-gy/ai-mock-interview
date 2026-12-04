import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { problem } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import type { PublicReport, ShareLink } from "./api";
import { SHARE_MESSAGES, ShareLinks } from "./ShareLinks";
import { SHARED_MESSAGES, SharedReport } from "./SharedReport";

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push: vi.fn() }), useParams: () => ({ token: "t" }) }));

const TOKEN = "A".repeat(43);

function link(overrides: Partial<ShareLink> = {}): ShareLink {
  return {
    id: 1, state: "ACTIVE", createdAt: "2026-12-06T00:00:00Z", expiresAt: "2026-12-13T00:00:00Z",
    revokedAt: null, viewCount: 0, lastViewedAt: null, ...overrides,
  };
}

const PUBLIC: PublicReport = {
  totalScore: 67.65, grade: "B",
  competencyScores: [{ competencyName: "문제 해결", weight: 30, score: 4, questionCount: 1 }],
  strengths: ["구조적으로 설명함"], weaknesses: ["수치가 부족함"],
  questions: [
    {
      seq: 1, competencyName: "문제 해결", question: "어려운 문제를 해결한 경험은?", answer: "연락처는 [전화번호] 입니다.", skipped: false, timedOut: false,
      followUps: [], score: 4, rationale: "근거", feedback: "피드백", improvedAnswer: "개선 답안", metrics: null,
    },
  ],
  answerMetrics: null, evaluatedAt: "2026-12-06T00:10:00Z", expiresAt: "2026-12-13T00:00:00Z",
};

afterEach(() => vi.restoreAllMocks());

describe("공유 링크 관리", () => {
  let links: ShareLink[];
  let created: unknown;

  beforeEach(() => {
    links = [];
    created = undefined;
    server.use(
      http.get("*/api/interviews/5/share-links", () => HttpResponse.json(links)),
      http.post("*/api/interviews/5/share-links", async ({ request }) => {
        created = await request.json();
        const made = link({ id: 9 });
        links = [made];
        return HttpResponse.json({ link: made, token: TOKEN, path: `/share/${TOKEN}` }, { status: 201 });
      }),
    );
  });

  it("[REQ-SHR-01] 기간을 고르지 않으면 7일로 만들고, 만든 링크를 한 번 보여 주며 복사할 수 있다", async () => {
    const user = userEvent.setup() // user-event가 클립보드 대역을 넣으므로 그 뒤에 감시한다
    const writeText = vi.spyOn(navigator.clipboard, "writeText");
    render(<ShareLinks interviewId={5} />);

    expect(await screen.findByText(SHARE_MESSAGES.empty)).toBeInTheDocument();
    expect(screen.getByLabelText("공유 기간")).toHaveValue("7");
    await user.click(screen.getByRole("button", { name: "공유 링크 만들기" }));

    const url = `${window.location.origin}/share/${TOKEN}`;
    expect(await screen.findByLabelText("새 공유 링크")).toHaveValue(url);
    expect(created).toEqual({ expiresInDays: 7 });
    expect(screen.getByText(SHARE_MESSAGES.onlyOnce)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "복사" }));
    expect(writeText).toHaveBeenCalledWith(url);
    expect(await screen.findByText(SHARE_MESSAGES.copied)).toBeInTheDocument();
  });

  it("[REQ-SHR-01] 1일과 30일을 고를 수 있다", async () => {
    render(<ShareLinks interviewId={5} />);
    const user = userEvent.setup();

    expect(within(await screen.findByLabelText("공유 기간")).getAllByRole("option").map((o) => o.textContent)).toEqual(["1일", "7일", "30일"]);
    await user.selectOptions(screen.getByLabelText("공유 기간"), "30");
    await user.click(screen.getByRole("button", { name: "공유 링크 만들기" }));

    await waitFor(() => expect(created).toEqual({ expiresInDays: 30 }));
  });

  it("[REQ-SHR-04] 링크마다 상태, 만료 시각, 열람 횟수, 마지막 열람 시각을 보여 준다", async () => {
    links = [
      link({ id: 1, viewCount: 3, lastViewedAt: "2026-12-06T01:00:00Z" }),
      link({ id: 2, state: "REVOKED", revokedAt: "2026-12-06T02:00:00Z" }),
      link({ id: 3, state: "EXPIRED" }),
    ];
    render(<ShareLinks interviewId={5} />);

    const items = within(await screen.findByRole("list", { name: "공유 링크 목록" })).getAllByRole("listitem");
    expect(items[0]).toHaveTextContent("열림");
    expect(items[0]).toHaveTextContent("열람 3회");
    expect(items[0]).toHaveTextContent("마지막 열람 2026. 12. 6.");
    expect(items[1]).toHaveTextContent("취소함");
    expect(items[2]).toHaveTextContent("만료");
    // 열린 링크에만 취소 버튼이 있다
    expect(within(items[0]).getByRole("button", { name: "취소" })).toBeInTheDocument();
    expect(within(items[1]).queryByRole("button")).not.toBeInTheDocument();
  });

  it("[REQ-SHR-03] 취소하면 서버에 알리고 목록을 다시 읽는다", async () => {
    links = [link({ id: 1 })];
    let revoked = 0;
    server.use(
      http.delete("*/api/share-links/1", () => {
        revoked += 1;
        links = [link({ id: 1, state: "REVOKED", revokedAt: "2026-12-06T02:00:00Z" })];
        return HttpResponse.json(links[0]);
      }),
    );
    vi.spyOn(window, "confirm").mockReturnValue(true);
    render(<ShareLinks interviewId={5} />);

    await userEvent.setup().click(await screen.findByRole("button", { name: "취소" }));

    await waitFor(() => expect(screen.getByRole("list", { name: "공유 링크 목록" })).toHaveTextContent("취소함"));
    expect(revoked).toBe(1);
  });
});

describe("공유 리포트 화면", () => {
  it("[REQ-SHR-02] 로그인 확인 없이 링크로 리포트를 보여 준다", async () => {
    let meCalls = 0;
    server.use(
      http.get(`*/api/public/reports/${TOKEN}`, () => HttpResponse.json(PUBLIC)),
      http.get("*/api/me", () => ((meCalls += 1), problem(401, "UNAUTHENTICATED"))),
    );
    render(<SharedReport token={TOKEN} />);

    expect(await screen.findByLabelText("등급")).toHaveTextContent("B");
    expect(screen.getByText("연락처는 [전화번호] 입니다.")).toBeInTheDocument();
    expect(screen.getByText(/까지 볼 수 있습니다/)).toBeInTheDocument();
    expect(meCalls).toBe(0);
  });

  it("[REQ-SHR-03] 만료되었거나 취소된 링크(410)는 새 링크를 요청하라고 안내한다", async () => {
    server.use(http.get(`*/api/public/reports/${TOKEN}`, () => problem(410, "SHARE_EXPIRED")));
    render(<SharedReport token={TOKEN} />);

    expect(await screen.findByRole("alert")).toHaveTextContent(SHARED_MESSAGES.gone);
  });

  it("[REQ-SHR-03] 없는 링크(404)는 찾을 수 없다고 안내한다", async () => {
    server.use(http.get(`*/api/public/reports/${TOKEN}`, () => problem(404, "NOT_FOUND")));
    render(<SharedReport token={TOKEN} />);

    expect(await screen.findByRole("alert")).toHaveTextContent(SHARED_MESSAGES.notFound);
  });
});
