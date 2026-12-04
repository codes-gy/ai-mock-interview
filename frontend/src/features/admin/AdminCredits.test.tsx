import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { ADMIN_CREDIT_MESSAGES, AdminCredits } from "./AdminCredits";

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push: vi.fn() }) }));

const RECENT = [
  { id: 9, userId: 7, action: "REVOKE", amount: 1, reason: "잘못 지급", adminId: 1, createdAt: "2026-12-05T01:00:00Z" },
  { id: 8, userId: null, action: "GRANT", amount: 5, reason: "보상", adminId: 1, createdAt: "2026-12-05T00:30:00Z" },
];

describe("운영자 이용권 관리", () => {
  let requests: { key: string | null; body: unknown }[];
  let balance: number;

  beforeEach(() => {
    requests = [];
    balance = 3;
    server.use(
      http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, role: "ADMIN" })),
      http.get("*/api/admin/credits/users", ({ request }) => {
        const email = new URL(request.url).searchParams.get("email");
        return email === "user@example.com" ? HttpResponse.json({ userId: 7, demo: false, balance }) : problem(404, "NOT_FOUND", "해당 이메일의 사용자가 없습니다");
      }),
      http.get("*/api/admin/credits/adjustments", () => HttpResponse.json(RECENT)),
      http.post("*/api/admin/credits/adjustments", async ({ request }) => {
        const body = (await request.json()) as { action: string; amount: number };
        requests.push({ key: request.headers.get("Idempotency-Key"), body });
        balance += body.action === "GRANT" ? body.amount : -body.amount;
        return HttpResponse.json({ ledgerEntryId: 10, userId: 7, action: body.action, amount: body.amount, balance, replayed: false });
      }),
    );
  });

  async function findUser(user: ReturnType<typeof userEvent.setup>, email = "user@example.com") {
    await user.type(await screen.findByLabelText("사용자 이메일"), email);
    await user.click(screen.getByRole("button", { name: "찾기" }));
  }

  it("[REQ-CRD-06] 이메일로 찾으면 사용자 번호와 현재 잔액을 보여 주고, 부여하면 사유와 멱등 키를 보내 잔액을 갱신한다", async () => {
    render(<AdminCredits />);
    const user = userEvent.setup();
    await findUser(user);

    const found = await screen.findByRole("region", { name: "찾은 사용자" });
    expect(found).toHaveTextContent("사용자 #7");
    expect(found).toHaveTextContent("3개");
    await user.clear(screen.getByLabelText("수량"));
    await user.type(screen.getByLabelText("수량"), "5");
    await user.type(screen.getByLabelText("사유"), "이벤트 보상");
    await user.click(screen.getByRole("button", { name: "부여하기" }));

    expect(await screen.findByRole("status")).toHaveTextContent("5개를 부여했습니다. 현재 잔액 8개");
    expect(found).toHaveTextContent("8개");
    expect(requests).toHaveLength(1);
    expect(requests[0].body).toEqual({ email: "user@example.com", action: "GRANT", amount: 5, reason: "이벤트 보상" });
    expect(requests[0].key).toBeTruthy();
  });

  it("[REQ-CRD-07] 회수를 고르면 회수 요청을 보내고, 잔액보다 많으면 서버 안내를 보여 준다", async () => {
    server.use(
      http.post("*/api/admin/credits/adjustments", () => problem(409, "INVALID_STATE", "잔액(3개)보다 많이 회수할 수 없습니다")),
    );
    render(<AdminCredits />);
    const user = userEvent.setup();
    await findUser(user);
    await screen.findByRole("region", { name: "찾은 사용자" });

    await user.selectOptions(screen.getByLabelText("처리"), "REVOKE");
    await user.clear(screen.getByLabelText("수량"));
    await user.type(screen.getByLabelText("수량"), "4");
    await user.type(screen.getByLabelText("사유"), "잘못 지급");
    await user.click(screen.getByRole("button", { name: "회수하기" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("잔액(3개)보다 많이 회수할 수 없습니다");
  });

  it.each([
    ["0", "사유"],
    ["101", "사유"],
    ["1", ""],
  ])("[REQ-CRD-06] 경계 수량 %s, 사유 '%s'이면 요청하지 않고 규칙을 안내한다", async (amount, reason) => {
    render(<AdminCredits />);
    const user = userEvent.setup();
    await findUser(user);
    await screen.findByRole("region", { name: "찾은 사용자" });

    await user.clear(screen.getByLabelText("수량"));
    await user.type(screen.getByLabelText("수량"), amount);
    if (reason) await user.type(screen.getByLabelText("사유"), reason);
    await user.click(screen.getByRole("button", { name: "부여하기" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(reason ? ADMIN_CREDIT_MESSAGES.amountRange : ADMIN_CREDIT_MESSAGES.reasonRequired);
    expect(requests).toHaveLength(0);
  });

  it("[REQ-CRD-06] 경계 수량 100은 보낸다", async () => {
    render(<AdminCredits />);
    const user = userEvent.setup();
    await findUser(user);
    await screen.findByRole("region", { name: "찾은 사용자" });

    await user.clear(screen.getByLabelText("수량"));
    await user.type(screen.getByLabelText("수량"), "100");
    await user.type(screen.getByLabelText("사유"), "보충");
    await user.click(screen.getByRole("button", { name: "부여하기" }));

    await waitFor(() => expect(requests).toHaveLength(1));
  });

  it("[REQ-CRD-06] 없는 이메일이면 찾을 수 없다고 안내하고 처리 양식을 보여 주지 않는다", async () => {
    render(<AdminCredits />);
    const user = userEvent.setup();
    await findUser(user, "nobody@example.com");

    expect(await screen.findByRole("alert")).toHaveTextContent("해당 이메일의 사용자가 없습니다");
    expect(screen.queryByRole("button", { name: "부여하기" })).not.toBeInTheDocument();
  });

  it("[REQ-CRD-06] 최근 처리 내역을 최신순으로 보여 주고 탈퇴한 사용자는 번호 대신 탈퇴로 표시한다", async () => {
    render(<AdminCredits />);

    const table = await screen.findByRole("table", { name: "최근 이용권 처리" });
    const rows = within(table).getAllByRole("row").slice(1);
    expect(rows[0]).toHaveTextContent("회수");
    expect(rows[0]).toHaveTextContent("#7");
    expect(rows[0]).toHaveTextContent("-1");
    expect(rows[0]).toHaveTextContent("잘못 지급");
    expect(rows[1]).toHaveTextContent("부여");
    expect(rows[1]).toHaveTextContent("탈퇴");
    expect(rows[1]).toHaveTextContent("+5");
  });

  it("[REQ-CRD-06] 처리하면 최근 처리 내역을 다시 불러온다", async () => {
    let loads = 0;
    server.use(http.get("*/api/admin/credits/adjustments", () => ((loads += 1), HttpResponse.json(RECENT))));
    render(<AdminCredits />);
    const user = userEvent.setup();
    await screen.findByRole("table", { name: "최근 이용권 처리" });
    await findUser(user);
    await screen.findByRole("region", { name: "찾은 사용자" });
    const before = loads;

    await user.type(screen.getByLabelText("사유"), "보상");
    await user.click(screen.getByRole("button", { name: "부여하기" }));

    await waitFor(() => expect(loads).toBe(before + 1));
  });
});
