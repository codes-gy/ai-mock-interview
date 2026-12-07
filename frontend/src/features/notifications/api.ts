import { api, type Schemas } from "@/lib/api/client";

export type NotificationItem = Schemas["NotificationView"];
export type NotificationList = Schemas["NotificationList"];

async function unwrap<T>(call: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await call;
  if (response.ok) return data as T;
  throw error ?? new Error(`HTTP ${response.status}`);
}

/** 내 알림 최신 30개와 안 읽은 알림 수 (REQ-NTF-02) */
export function listNotifications() {
  return unwrap(api.GET("/api/notifications"));
}

export async function markNotificationRead(id: number): Promise<void> {
  await unwrap(api.POST("/api/notifications/{id}/read", { params: { path: { id } } }));
}

export async function markAllNotificationsRead(): Promise<void> {
  await unwrap(api.POST("/api/notifications/read-all"));
}

/** 알림 시각: 1분 안은 "방금", 1시간 안은 "N분 전", 하루 안은 "N시간 전", 그 뒤는 날짜 */
export function relativeTime(iso: string, now = Date.now()): string {
  const diff = Math.max(0, now - new Date(iso).getTime());
  const minutes = Math.floor(diff / 60_000);
  if (minutes < 1) return "방금";
  if (minutes < 60) return `${minutes}분 전`;
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return `${hours}시간 전`;
  return new Date(iso).toLocaleDateString("ko-KR", { timeZone: "Asia/Seoul" });
}
