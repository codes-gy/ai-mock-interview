import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { SETTINGS_MESSAGES, SettingsView } from "./SettingsView";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router }));

beforeEach(() => {
  router.replace.mockReset();
  server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
});

describe("설정", () => {
  it("[REQ-RET-03] 데이터 삭제는 확인 대화상자에서 확인해야 지우고, 지우면 안내를 보여 준다", async () => {
    let deleted = 0;
    server.use(
      http.delete("*/api/me/data", () => {
        deleted++;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    render(<SettingsView />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "내 데이터 삭제" }));
    const dialog = screen.getByRole("dialog", { name: "내 데이터를 모두 지울까요?" });
    await user.click(within(dialog).getByRole("button", { name: "취소" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(deleted).toBe(0);

    await user.click(screen.getByRole("button", { name: "내 데이터 삭제" }));
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "지우기" }));

    expect(await screen.findByRole("status")).toHaveTextContent(SETTINGS_MESSAGES.dataDeleted);
    expect(deleted).toBe(1);
  });

  it("[REQ-RET-03] 진행 중인 면접이 있어 지울 수 없으면 서버의 안내를 보여 준다", async () => {
    server.use(http.delete("*/api/me/data", () => problem(409, "INVALID_STATE", "진행 중인 면접이 있습니다. 면접을 끝내거나 포기한 뒤 지워 주세요")));
    render(<SettingsView />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "내 데이터 삭제" }));
    await user.click(within(screen.getByRole("dialog")).getByRole("button", { name: "지우기" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("진행 중인 면접이 있습니다");
  });

  it("[REQ-RET-02] 탈퇴는 확인 대화상자에서 확인하면 계정을 지우고 로그인 화면으로 간다", async () => {
    let withdrawn = false;
    server.use(
      http.delete("*/api/me", () => {
        withdrawn = true;
        return new HttpResponse(null, { status: 204 });
      }),
    );
    render(<SettingsView />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "회원 탈퇴" }));
    const dialog = screen.getByRole("dialog", { name: "정말 탈퇴할까요?" });
    expect(dialog).toHaveTextContent("이용권 내역은 개인을 알 수 없게 바꿔 남깁니다");
    await user.click(within(dialog).getByRole("button", { name: "탈퇴하기" }));

    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/login"));
    expect(withdrawn).toBe(true);
  });

  it("[REQ-RET-02] 데모 계정은 탈퇴 버튼 대신 탈퇴할 수 없다는 안내를 보여 준다", async () => {
    server.use(http.get("*/api/me", () => HttpResponse.json({ ...TEST_ME, isDemo: true })));
    render(<SettingsView />);

    expect(await screen.findByText(SETTINGS_MESSAGES.demoCannotWithdraw)).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "회원 탈퇴" })).not.toBeInTheDocument();
  });

  it("[REQ-RET-01] 이력서 원본 보관 기간을 안내한다", async () => {
    render(<SettingsView />);

    expect(await screen.findByText(SETTINGS_MESSAGES.retention)).toBeInTheDocument();
  });
});
