import { http, HttpResponse } from "msw";

/** 기본(정상) 응답. 테스트에서 server.use(...)로 오류 응답을 덮어쓴다. */
export const handlers = [
  http.get("*/api/system/info", () => HttpResponse.json({ version: "0.1.0", llmProvider: "fake" })),
  // 기본은 로그인하지 않은 상태: /api/me 401, 토큰 갱신도 401
  http.get("*/api/me", () => problem(401, "UNAUTHENTICATED")),
  http.post("*/api/auth/refresh", () => problem(401, "UNAUTHENTICATED")),
  // 대시보드의 최근 면접 (기록 없음)
  http.get("*/api/interviews", () => HttpResponse.json([])),
  // 머리말의 알림 종이 모든 화면에서 읽는다 (REQ-NTF-02)
  http.get("*/api/notifications", () => HttpResponse.json({ unreadCount: 0, items: [] })),
  // 대시보드의 성장 추적 (기록 없음)
  http.get("*/api/growth", () => HttpResponse.json({ sessions: [], competencyTrends: [], weakCompetencies: [], weakThreshold: 3, window: 3 })),
  // 이력서가 없는 사용자 (면접 시작 화면이 이력서 목록을 함께 읽는다)
  http.get("*/api/resumes", () => HttpResponse.json([])),
  // 운영 대시보드의 이용권 최근 처리 내역 (Issue #83). 운영자 화면을 그리는 테스트가 따로 정하지 않으면 비어 있다
  http.get("*/api/admin/credits/adjustments", () => HttpResponse.json([])),
];

/** 테스트용 로그인 사용자 (형식만 맞춘 가짜 값) */
export const TEST_ME = { id: 1, email: "user@example.com", role: "USER", isDemo: false, creditBalance: 3 } as const;

/** Problem Details 오류 응답을 만든다. */
export function problem(status: number, code: string, detail = "") {
  return HttpResponse.json(
    { type: `https://mock-interview/errors/${code.toLowerCase()}`, title: code, status, code, detail },
    { status, headers: { "Content-Type": "application/problem+json" } },
  );
}
