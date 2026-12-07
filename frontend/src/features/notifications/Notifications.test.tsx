import { act, render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { FakeEventSource } from "@/test/fake-event-source";
import { server } from "@/test/msw/server";
import type { NotificationItem } from "./api";
import { NOTIFICATION_MESSAGES, NotificationCenter } from "./NotificationCenter";

const router = { push: vi.fn(), replace: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router, usePathname: () => "/dashboard" }));

function item(overrides: Partial<NotificationItem> = {}): NotificationItem {
  return {
    id: 1,
    kind: "REPORT_READY",
    title: "면접 리포트가 나왔습니다",
    body: "역량별 점수와 질문별 피드백을 확인해 보세요.",
    link: "/interviews/5/report",
    createdAt: new Date().toISOString(),
    read: false,
    ...overrides,
  };
}

/** 알림 API: 목록은 바꿀 수 있고, 읽음 요청을 기록한다 */
function serve(initial: { unreadCount: number; items: NotificationItem[] }) {
  let current = initial;
  const reads: string[] = [];
  server.use(
    http.get("*/api/notifications", () => HttpResponse.json(current)),
    http.post("*/api/notifications/read-all", () => {
      reads.push("all");
      current = { unreadCount: 0, items: current.items.map((i) => ({ ...i, read: true })) };
      return new HttpResponse(null, { status: 204 });
    }),
    http.post("*/api/notifications/:id/read", ({ params }) => {
      reads.push(String(params.id));
      return new HttpResponse(null, { status: 204 });
    }),
  );
  return { reads, set: (next: typeof initial) => (current = next) };
}

beforeEach(() => {
  router.push.mockReset();
  FakeEventSource.install();
});

describe("알림 종", () => {
  it("[REQ-NTF-02] 안 읽은 알림 수를 종에 보여 주고, 열면 최신 알림 목록이 보인다", async () => {
    serve({ unreadCount: 2, items: [item(), item({ id: 2, kind: "POSTING_ANALYZED", title: "공고 역량 분석이 끝났습니다", link: "/job-postings/3", read: true })] });
    render(<NotificationCenter />);
    const user = userEvent.setup();

    const bell = await screen.findByRole("button", { name: "알림, 안 읽은 알림 2개" });
    expect(within(bell).getByText("2")).toBeInTheDocument();
    await user.click(bell);

    const list = screen.getByRole("list", { name: "알림 목록" });
    const rows = within(list).getAllByRole("link");
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent("면접 리포트가 나왔습니다");
    expect(rows[0]).toHaveTextContent("방금");
    expect(rows[0]).toHaveAttribute("href", "/interviews/5/report");
    expect(bell).toHaveAttribute("aria-expanded", "true");
  });

  it("[REQ-NTF-02] 알림을 누르면 읽음으로 바꾸고 결과 화면으로 간다", async () => {
    const api = serve({ unreadCount: 1, items: [item({ id: 7 })] });
    render(<NotificationCenter />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: /^알림/ }));
    await user.click(screen.getByRole("link", { name: /면접 리포트가 나왔습니다/ }));

    await waitFor(() => expect(api.reads).toEqual(["7"]));
    expect(screen.queryByRole("list", { name: "알림 목록" })).not.toBeInTheDocument(); // 누르면 닫힌다
  });

  it("[REQ-NTF-02] 모두 읽음을 누르면 종의 숫자가 사라진다", async () => {
    const api = serve({ unreadCount: 1, items: [item()] });
    render(<NotificationCenter />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "알림, 안 읽은 알림 1개" }));
    await user.click(screen.getByRole("button", { name: "모두 읽음" }));

    expect(await screen.findByRole("button", { name: "알림" })).toBeInTheDocument();
    expect(api.reads).toEqual(["all"]);
  });

  it("[REQ-NTF-02] 경계 알림이 없으면 빈 안내를 보여 준다", async () => {
    serve({ unreadCount: 0, items: [] });
    render(<NotificationCenter />);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "알림" }));

    expect(screen.getByText(NOTIFICATION_MESSAGES.empty)).toBeInTheDocument();
  });
});

describe("잠깐 뜨는 알림", () => {
  it("[REQ-NTF-03] 작업이 끝났다는 실시간 이벤트가 오면 목록을 다시 읽고 새 알림을 화면 구석에 잠깐 띄운다", async () => {
    const api = serve({ unreadCount: 0, items: [] });
    render(<NotificationCenter />);
    await screen.findByRole("button", { name: "알림" });
    const source = await waitFor(() => FakeEventSource.latest());

    api.set({ unreadCount: 1, items: [item({ id: 9 })] });
    act(() => source.emit("NOTIFICATION", { type: "NOTIFICATION", resourceType: "NOTIFICATION", resourceId: 9, status: "REPORT_READY" }));

    const toast = await screen.findByRole("status", { name: "새 알림" });
    expect(toast).toHaveTextContent("면접 리포트가 나왔습니다");
    expect(within(toast).getByRole("link", { name: "보기" })).toHaveAttribute("href", "/interviews/5/report");
    expect(await screen.findByRole("button", { name: "알림, 안 읽은 알림 1개" })).toBeInTheDocument();
  });

  it("[REQ-NTF-03] 닫기를 누르면 잠깐 뜬 알림이 사라진다(알림 목록에는 남는다)", async () => {
    const api = serve({ unreadCount: 0, items: [] });
    render(<NotificationCenter />);
    await screen.findByRole("button", { name: "알림" });
    const source = await waitFor(() => FakeEventSource.latest());
    api.set({ unreadCount: 1, items: [item({ id: 9 })] });
    act(() => source.emit("NOTIFICATION", { type: "NOTIFICATION", resourceType: "NOTIFICATION", resourceId: 9, status: "REPORT_READY" }));

    const toast = await screen.findByRole("status", { name: "새 알림" });
    await userEvent.click(within(toast).getByRole("button", { name: "알림 닫기" }));

    expect(screen.queryByText("면접 리포트가 나왔습니다")).not.toBeInTheDocument();
    expect(screen.getByRole("button", { name: "알림, 안 읽은 알림 1개" })).toBeInTheDocument();
  });

  it("[REQ-NTF-03] 다른 종류의 실시간 이벤트(상태 바뀜)에는 알림을 띄우지 않는다", async () => {
    serve({ unreadCount: 0, items: [] });
    render(<NotificationCenter />);
    await screen.findByRole("button", { name: "알림" });
    const source = await waitFor(() => FakeEventSource.latest());

    act(() => source.emit("STATUS_CHANGED", { type: "STATUS_CHANGED", resourceType: "JOB_POSTING", resourceId: 3, status: "DONE" }));
    await new Promise((r) => setTimeout(r, 20));

    expect(screen.queryByRole("status", { name: "새 알림" })).not.toBeInTheDocument();
  });
});
