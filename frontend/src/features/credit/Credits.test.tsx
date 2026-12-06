import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { AppHeader } from "@/features/layout/AppHeader";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { CreditsView } from "./CreditsView";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/dashboard" }));

/** 형식만 맞춘 가짜 내역. API는 오래된 것부터 준다 */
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
  it("[REQ-CRD-05] 잔액과 내역(유형, 수량, 시각)을 최신 내역이 맨 위에 오게 보여 준다", async () => {
    server.use(http.get("*/api/credits/ledger", () => HttpResponse.json(LEDGER)));
    render(<CreditsView />);

    expect(await screen.findByLabelText("이용권 잔액")).toHaveTextContent("3개");
    const rows = within(screen.getByRole("table", { name: "이용권 내역" })).getAllByRole("row").slice(1);
    expect(rows).toHaveLength(3);
    expect(rows[0]).toHaveTextContent("환불");
    expect(rows[0]).toHaveTextContent("+1");
    expect(rows[0]).toHaveTextContent("시스템 오류");
    expect(rows[1]).toHaveTextContent("면접 사용");
    expect(rows[1]).toHaveTextContent("-1");
    expect(rows[2]).toHaveTextContent("가입 지급");
    expect(rows[2]).toHaveTextContent("+3");
    expect(rows[2]).toHaveTextContent("2026. 12. 5. 오전 9:00"); // 한국 시간
  });

  it("[REQ-CRD-05] 같은 시각의 내역은 나중에 생긴 것(번호가 큰 것)이 위에 온다", async () => {
    server.use(
      http.get("*/api/credits/ledger", () =>
        HttpResponse.json({
          balance: 7,
          entries: [
            { id: 4, type: "PURCHASE", amount: 5, createdAt: "2026-12-05T00:00:00Z" },
            { id: 5, type: "USE", amount: -1, interviewId: 12, createdAt: "2026-12-05T00:00:00Z" },
          ],
        }),
      ),
    );
    render(<CreditsView />);

    const rows = within(await screen.findByRole("table", { name: "이용권 내역" })).getAllByRole("row").slice(1);
    expect(rows[0]).toHaveTextContent("면접 사용");
    expect(rows[1]).toHaveTextContent("충전");
  });

  it("[REQ-CRD-06][REQ-CRD-07] 운영자 지급과 회수는 다른 유형과 구분해 사유와 함께 보여 준다", async () => {
    server.use(
      http.get("*/api/credits/ledger", () =>
        HttpResponse.json({
          balance: 4,
          entries: [
            { id: 1, type: "GRANT", amount: 3, createdAt: "2026-12-05T00:00:00Z", note: null },
            { id: 2, type: "ADMIN_GRANT", amount: 2, createdAt: "2026-12-05T00:10:00Z", note: "이벤트 보상" },
            { id: 3, type: "ADMIN_REVOKE", amount: -1, createdAt: "2026-12-05T00:20:00Z", note: "잘못 지급" },
          ],
        }),
      ),
    );
    render(<CreditsView />);

    const rows = within(await screen.findByRole("table", { name: "이용권 내역" })).getAllByRole("row").slice(1);
    expect(rows[0]).toHaveTextContent("운영자 회수");
    expect(rows[0]).toHaveTextContent("잘못 지급");
    expect(rows[0]).toHaveTextContent("-1");
    expect(rows[1]).toHaveTextContent("운영자 지급");
    expect(rows[1]).toHaveTextContent("이벤트 보상");
    expect(rows[1]).toHaveTextContent("+2");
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

// 잔액 표시는 대시보드에서 모든 화면의 공통 머리말로 옮겼다 (Issue #81)
describe("머리말 잔액 표시", () => {
  it("[REQ-CRD-01] 공통 머리말에 남은 이용권 수와 이용권 화면 링크를 보여 준다", async () => {
    server.use(http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, creditBalance: 2 })));
    render(<AppHeader />);

    const link = await screen.findByRole("link", { name: /이용권 2개/ });
    expect(link).toHaveAttribute("href", "/credits");
  });
});

describe("이용권 충전", () => {
  const AFTER = {
    balance: 13,
    entries: [...LEDGER.entries, { id: 4, type: "PURCHASE", amount: 10, createdAt: "2026-12-05T00:20:00Z" }],
  };

  /** 원장은 충전 전에는 LEDGER, 승인된 충전이 있으면 AFTER를 돌려준다. 결제 응답은 테스트마다 정한다 */
  function serve(pay: (key: string | null, body: { bundle: number }) => Response | Promise<Response>) {
    const keys: (string | null)[] = [];
    let charged = false;
    server.use(
      http.get("*/api/credits/ledger", () => HttpResponse.json(charged ? AFTER : LEDGER)),
      http.post("*/api/credits/purchases", async ({ request }) => {
        const key = request.headers.get("Idempotency-Key");
        keys.push(key);
        const response = await pay(key, (await request.json()) as { bundle: number });
        if (response.status === 200) charged = true;
        return response;
      }),
    );
    return keys;
  }

  const approved = (bundle: number) =>
    HttpResponse.json({ purchaseId: 1, bundle, status: "APPROVED", balance: 3 + bundle, replayed: false });

  it("[REQ-CRD-02] 5, 10, 30개 묶음 중 하나를 골라 충전할 수 있고 기본 선택은 5개다", async () => {
    serve(() => approved(5));
    render(<CreditsView />);

    const group = await screen.findByRole("radiogroup", { name: "충전 묶음" });
    const options = within(group).getAllByRole("radio");
    expect(options.map((o) => o.getAttribute("value"))).toEqual(["5", "10", "30"]);
    expect(within(group).getByRole("radio", { name: "5개" })).toBeChecked();
  });

  it("[REQ-CRD-02] 충전하면 결제 중을 보여 준 뒤 잔액과 내역을 갱신한다", async () => {
    let release: () => void = () => undefined;
    const sent: { bundle: number }[] = [];
    serve(async (_key, body) => {
      sent.push(body);
      await new Promise<void>((resolve) => (release = resolve));
      return approved(body.bundle);
    });
    render(<CreditsView />);

    await userEvent.click(await screen.findByRole("radio", { name: "10개" }));
    await userEvent.click(screen.getByRole("button", { name: "충전하기" }));

    expect(await screen.findByRole("button", { name: "결제 중…" })).toBeDisabled();
    release();
    expect(await screen.findByText("이용권 10개를 충전했습니다.")).toBeInTheDocument();
    expect(screen.getByLabelText("이용권 잔액")).toHaveTextContent("13개");
    const rows = within(screen.getByRole("table", { name: "이용권 내역" })).getAllByRole("row").slice(1);
    expect(rows[0]).toHaveTextContent("충전"); // 방금 충전한 내역이 맨 위
    expect(rows[0]).toHaveTextContent("+10");
    expect(sent).toEqual([{ bundle: 10 }]);
  });

  it("[REQ-CRD-02] 결제가 거절되면 실패를 알리고 잔액은 그대로다", async () => {
    serve(() => problem(402, "PAYMENT_DECLINED"));
    render(<CreditsView />);

    await userEvent.click(await screen.findByRole("button", { name: "충전하기" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("결제가 거절되었습니다. 충전되지 않았으니 다시 시도해 주세요.");
    expect(screen.getByLabelText("이용권 잔액")).toHaveTextContent("3개");
    expect(screen.getByRole("button", { name: "충전하기" })).toBeEnabled();
  });

  it("[REQ-CRD-02] 시간 초과 뒤 다시 누르면 같은 멱등 키로 재시도해 한 번만 충전된다", async () => {
    let first = true;
    const keys = serve((_key, body) => {
      if (first) {
        first = false;
        return problem(504, "PAYMENT_TIMEOUT");
      }
      return approved(body.bundle);
    });
    render(<CreditsView />);

    await userEvent.click(await screen.findByRole("button", { name: "충전하기" }));
    expect(await screen.findByRole("alert")).toHaveTextContent("결제 응답이 늦어 충전되지 않았습니다.");
    await userEvent.click(screen.getByRole("button", { name: "충전하기" }));

    expect(await screen.findByText("이용권 5개를 충전했습니다.")).toBeInTheDocument();
    expect(keys).toHaveLength(2);
    expect(keys[0]).toBeTruthy();
    expect(keys[1]).toBe(keys[0]);
  });

  it("[REQ-CRD-02] 충전하기를 빠르게 두 번 눌러도 결제 요청은 한 번이다", async () => {
    let release: () => void = () => undefined;
    const keys = serve(async (_key, body) => {
      await new Promise<void>((resolve) => (release = resolve));
      return approved(body.bundle);
    });
    render(<CreditsView />);

    const button = await screen.findByRole("button", { name: "충전하기" });
    await userEvent.dblClick(button);
    release();

    expect(await screen.findByText("이용권 5개를 충전했습니다.")).toBeInTheDocument();
    expect(keys).toHaveLength(1);
  });

  it("[REQ-CRD-02] 거절 뒤 다시 시도하거나 성공 뒤 또 충전하면 새 멱등 키를 쓴다", async () => {
    let decline = true;
    const keys = serve((_key, body) => {
      if (decline) {
        decline = false;
        return problem(402, "PAYMENT_DECLINED");
      }
      return approved(body.bundle);
    });
    render(<CreditsView />);

    await userEvent.click(await screen.findByRole("button", { name: "충전하기" }));
    await screen.findByRole("alert");
    await userEvent.click(screen.getByRole("button", { name: "충전하기" }));
    await screen.findByText("이용권 5개를 충전했습니다.");
    await userEvent.click(screen.getByRole("button", { name: "충전하기" }));
    await vi.waitFor(() => expect(keys).toHaveLength(3));

    expect(new Set(keys).size).toBe(3);
  });
});
