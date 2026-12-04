import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { Dashboard } from "@/features/auth/Dashboard";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { CreditsView } from "./CreditsView";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router }));

/** 형식만 맞춘 가짜 내역 (시간순) */
const LEDGER = {
  balance: 3,
  entries: [
    { id: 1, type: "GRANT", amount: 3, createdAt: "2026-12-05T00:00:00Z" },
    { id: 2, type: "USE", amount: -1, interviewId: 11, createdAt: "2026-12-05T00:05:00Z" },
    { id: 3, type: "REFUND", amount: 1, interviewId: 11, reason: "SYSTEM_FAILURE", createdAt: "2026-12-05T00:10:00Z" },
  ],
};

beforeEach(() => {
  router.replace.mockReset();
  server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
});

describe("이용권 화면", () => {
  it("[REQ-CRD-05] 잔액과 내역(유형, 수량, 시각)을 시간순으로 보여 준다", async () => {
    server.use(http.get("*/api/credits/ledger", () => HttpResponse.json(LEDGER)));
    render(<CreditsView />);

    expect(await screen.findByLabelText("이용권 잔액")).toHaveTextContent("3개");
    const rows = within(screen.getByRole("table", { name: "이용권 내역" })).getAllByRole("row").slice(1);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toHaveTextContent("가입 지급");
    expect(rows[0]).toHaveTextContent("+3");
    expect(rows[0]).toHaveTextContent("2026. 12. 5. 오전 9:00"); // 한국 시간
    expect(rows[1]).toHaveTextContent("면접 사용");
    expect(rows[1]).toHaveTextContent("-1");
    expect(rows[2]).toHaveTextContent("환불");
    expect(rows[2]).toHaveTextContent("+1");
    expect(rows[2]).toHaveTextContent("시스템 오류");
  });

  it("[REQ-CRD-05] 내역이 없으면 빈 상태 안내를 보여 준다", async () => {
    server.use(http.get("*/api/credits/ledger", () => HttpResponse.json({ balance: 0, entries: [] })));
    render(<CreditsView />);

    expect(await screen.findByText("아직 이용권 내역이 없습니다.")).toBeInTheDocument();
    expect(screen.getByLabelText("이용권 잔액")).toHaveTextContent("0개");
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("[REQ-CRD-05] 내역 조회가 실패하면 오류 메시지를 보여 주고 다시 시도할 수 있다", async () => {
    let fail = true;
    server.use(
      http.get("*/api/credits/ledger", () => (fail ? problem(500, "INTERNAL_ERROR") : HttpResponse.json(LEDGER))),
    );
    render(<CreditsView />);

    expect(await screen.findByRole("alert")).toHaveTextContent("일시적인 오류가 발생했습니다.");
    fail = false;
    await userEvent.click(screen.getByRole("button", { name: "다시 시도" }));

    expect(await screen.findByLabelText("이용권 잔액")).toHaveTextContent("3개");
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("[REQ-CRD-05] 로그인하지 않았으면 로그인 화면으로 보낸다", async () => {
    server.use(http.get("*/api/me", () => problem(401, "UNAUTHENTICATED")));
    render(<CreditsView />);

    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/login"));
  });
});

describe("대시보드 잔액 표시", () => {
  it("[REQ-CRD-01] 대시보드에 남은 이용권 수와 이용권 화면 링크를 보여 준다", async () => {
    server.use(http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, creditBalance: 2 })));
    render(<Dashboard />);

    const link = await screen.findByRole("link", { name: /이용권 2개/ });
    expect(link).toHaveAttribute("href", "/credits");
  });
});
