"use client";

import { Bell, CheckCheck, X } from "lucide-react";
import Link from "next/link";
import { useCallback, useEffect, useId, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { NOTIFICATION, subscribeUserEvents } from "@/lib/events";
import { badgeClass, buttonClass, cx } from "@/lib/ui";
import { listNotifications, markAllNotificationsRead, markNotificationRead, type NotificationItem, type NotificationList, relativeTime } from "./api";

export const NOTIFICATION_MESSAGES = {
  empty: "새 알림이 없습니다. 공고 분석이나 면접 평가가 끝나면 여기에 알려 드립니다.",
} as const;

/** 잠깐 뜨는 알림이 저절로 사라지기까지(ms) */
export const TOAST_MILLIS = 6_000;

/**
 * 알림 (REQ-NTF-02, 03): 머리말의 종 버튼과 화면 구석에 잠깐 뜨는 알림.
 * 종에는 안 읽은 알림 수가 보이고, 누르면 최신 알림 목록이 열린다. 알림을 누르면 읽음으로 바꾸고 결과 화면으로 간다.
 * 서버가 실시간 이벤트(NOTIFICATION)를 보내면 목록을 다시 읽고 새 알림을 잠깐 띄운다.
 */
export function NotificationCenter() {
  const [list, setList] = useState<NotificationList | null>(null);
  const [open, setOpen] = useState(false);
  const [toasts, setToasts] = useState<NotificationItem[]>([]);
  const panelId = useId();
  const root = useRef<HTMLDivElement>(null);
  // 잠깐 뜨는 알림의 타이머가 다시 그릴 때마다 처음부터 돌지 않게 같은 함수를 넘긴다
  const closeToast = useCallback((id: number) => setToasts((prev) => prev.filter((t) => t.id !== id)), []);

  // 값이 바뀌면 목록을 다시 읽는다. toastId가 있으면 그 알림을 잠깐 띄운다 (실시간 이벤트, 재연결, 읽음 실패)
  const [request, setRequest] = useState<{ n: number; toastId?: number }>({ n: 0 });
  const reload = useCallback((toastId?: number) => setRequest((r) => ({ n: r.n + 1, toastId })), []);

  useEffect(() => {
    let active = true;
    listNotifications()
      .then((next) => {
        if (!active) return;
        setList(next);
        const fresh = request.toastId === undefined ? undefined : next.items.find((i) => i.id === request.toastId);
        if (fresh) setToasts((prev) => [fresh, ...prev.filter((t) => t.id !== fresh.id)].slice(0, 3));
      })
      .catch(() => undefined); // 알림을 못 읽어도 화면은 그대로 쓴다. 다음 이벤트나 화면 이동 때 다시 읽는다
    return () => {
      active = false;
    };
  }, [request]);

  useEffect(
    () =>
      subscribeUserEvents({
        onEvent: (event) => {
          if (event.type === NOTIFICATION) reload(event.resourceId);
        },
        onOpen: () => reload(), // 연결 전에 생긴 알림도 종에 반영한다
      }),
    [reload],
  );

  // 바깥을 누르거나 Esc를 누르면 목록을 닫는다
  useEffect(() => {
    if (!open) return;
    const onPointer = (e: PointerEvent) => {
      if (root.current && !root.current.contains(e.target as Node)) setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && setOpen(false);
    document.addEventListener("pointerdown", onPointer);
    document.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("pointerdown", onPointer);
      document.removeEventListener("keydown", onKey);
    };
  }, [open]);

  async function openItem(item: NotificationItem) {
    setOpen(false);
    setToasts((prev) => prev.filter((t) => t.id !== item.id));
    if (item.read) return;
    setList((prev) => prev && { unreadCount: Math.max(0, prev.unreadCount - 1), items: prev.items.map((i) => (i.id === item.id ? { ...i, read: true } : i)) });
    try {
      await markNotificationRead(item.id);
    } catch {
      reload();
    }
  }

  async function readAll() {
    try {
      await markAllNotificationsRead();
    } finally {
      reload();
    }
  }

  if (!list) return null;
  const unread = list.unreadCount;

  return (
    <>
      <div ref={root} className="relative">
        <button
          type="button"
          aria-expanded={open}
          aria-controls={panelId}
          onClick={() => setOpen((v) => !v)}
          className="relative grid size-8 place-items-center rounded-full sm:size-9 text-muted hover:bg-zinc-100 hover:text-zinc-900 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
        >
          <Bell aria-hidden="true" className="size-5" />
          <span className="sr-only">{unread > 0 ? `알림, 안 읽은 알림 ${unread}개` : "알림"}</span>
          {unread > 0 && (
            <span aria-hidden="true" className="absolute -top-0.5 -right-0.5 grid h-4.5 min-w-4.5 place-items-center rounded-full bg-danger-solid px-1 text-[0.65rem] leading-none font-bold text-white tabular-nums">
              {unread > 99 ? "99+" : unread}
            </span>
          )}
        </button>

        {open && (
          <div
            id={panelId}
            role="region"
            aria-label="알림"
            className="card absolute top-11 right-0 z-30 flex w-[min(24rem,calc(100vw-2rem))] flex-col overflow-hidden shadow-xl ring-1 ring-line"
          >
            <div className="flex items-center justify-between gap-2 border-b border-line px-4 py-3">
              <h2 className="text-base font-bold">알림</h2>
              {unread > 0 && (
                <button type="button" onClick={() => void readAll()} className={buttonClass("secondary", "sm")}>
                  <CheckCheck aria-hidden="true" className="size-4" />
                  모두 읽음
                </button>
              )}
            </div>
            {list.items.length === 0 ? (
              <p className="px-4 py-8 text-center text-sm leading-relaxed text-muted">{NOTIFICATION_MESSAGES.empty}</p>
            ) : (
              <ul aria-label="알림 목록" className="max-h-[min(28rem,70vh)] divide-y divide-line overflow-y-auto">
                {list.items.map((item) => (
                  <li key={item.id}>
                    <Link
                      href={item.link}
                      onClick={() => void openItem(item)}
                      className={cx("flex gap-3 px-4 py-3 hover:bg-zinc-50 dark:hover:bg-zinc-800", !item.read && "bg-primary-soft/60")}
                    >
                      <span aria-hidden="true" className={cx("mt-1.5 size-2 shrink-0 rounded-full", item.read ? "bg-transparent" : "bg-primary")} />
                      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                        <span className={cx("text-sm", item.read ? "font-medium" : "font-bold")}>{item.title}</span>
                        <span className="text-xs leading-relaxed text-muted">{item.body}</span>
                        <span className="text-xs text-muted">{relativeTime(item.createdAt)}</span>
                      </span>
                      {!item.read && <span className="sr-only">안 읽음</span>}
                    </Link>
                  </li>
                ))}
              </ul>
            )}
          </div>
        )}
      </div>

      <Toasts toasts={toasts} onOpen={(t) => void openItem(t)} onClose={closeToast} />
    </>
  );
}

/**
 * 화면 오른쪽 아래에 잠깐 뜨는 알림. 화면 읽기에는 내용을 한 번 읽어 준다.
 * 머리말은 흐림 효과(backdrop-filter) 때문에 fixed 위치의 기준이 되므로, 머리말 밖(body)에 그린다
 */
function Toasts({ toasts, onOpen, onClose }: { toasts: NotificationItem[]; onOpen: (t: NotificationItem) => void; onClose: (id: number) => void }) {
  if (toasts.length === 0) return null;
  return createPortal(
    <div className="pointer-events-none fixed right-4 bottom-4 z-40 flex w-[min(22rem,calc(100vw-2rem))] flex-col gap-2">
      {toasts.map((toast) => (
        <Toast key={toast.id} toast={toast} onOpen={onOpen} onClose={onClose} />
      ))}
    </div>,
    document.body,
  );
}

function Toast({ toast, onOpen, onClose }: { toast: NotificationItem; onOpen: (t: NotificationItem) => void; onClose: (id: number) => void }) {
  useEffect(() => {
    const timer = setTimeout(() => onClose(toast.id), TOAST_MILLIS);
    return () => clearTimeout(timer);
  }, [toast.id, onClose]);
  const failed = toast.kind.endsWith("FAILED");
  return (
    <div role="status" aria-label="새 알림" className="card pointer-events-auto flex items-start gap-3 p-4 shadow-xl ring-1 ring-line motion-safe:animate-[fade-in_0.2s_ease-out]">
      <span className={badgeClass(failed ? "danger" : "info", "mt-0.5 shrink-0")}>{failed ? "실패" : "알림"}</span>
      <div className="flex min-w-0 flex-1 flex-col gap-1">
        <p className="text-sm font-bold">{toast.title}</p>
        <p className="text-xs leading-relaxed text-muted">{toast.body}</p>
        <Link href={toast.link} onClick={() => onOpen(toast)} className="w-fit text-sm font-semibold text-primary-700 hover:underline">
          보기
        </Link>
      </div>
      <button type="button" aria-label="알림 닫기" onClick={() => onClose(toast.id)} className="grid size-7 shrink-0 place-items-center rounded-full text-muted hover:bg-zinc-100 dark:hover:bg-zinc-800">
        <X aria-hidden="true" className="size-4" />
      </button>
    </div>
  );
}
