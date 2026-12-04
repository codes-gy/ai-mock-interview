import { api, type Schemas } from "@/lib/api/client";

export type Report = Schemas["ReportView"];
export type QuestionFeedback = Schemas["QuestionFeedbackView"];
export type AnswerMetrics = Schemas["AnswerMetricsView"];
export type MetricsSummary = Schemas["AnswerMetricsSummaryView"];

/** SSE 이벤트의 resourceType (백엔드 evaluation.application.REPORT_RESOURCE). resourceId는 면접 ID */
export const REPORT_RESOURCE = "INTERVIEW_REPORT";

async function unwrap<T>(call: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await call;
  if (response.ok) return data as T;
  throw error ?? new Error(`HTTP ${response.status}`);
}

export function getReport(id: number) {
  return unwrap(api.GET("/api/interviews/{id}/report", { params: { path: { id } } }));
}

export function retryReport(id: number) {
  return unwrap(api.POST("/api/interviews/{id}/report/retry", { params: { path: { id } } }));
}

export type ShareLink = Schemas["ShareLinkView"];
export type CreatedShareLink = Schemas["CreatedShareLink"];
export type PublicReport = Schemas["PublicReportView"];

/** 공유 기간 (기획서 7장: 1, 7, 30일, 기본 7일) */
export const SHARE_PERIODS = [1, 7, 30] as const;
export const DEFAULT_SHARE_DAYS = 7;

export function listShareLinks(interviewId: number) {
  return unwrap(api.GET("/api/interviews/{id}/share-links", { params: { path: { id: interviewId } } }));
}

export function createShareLink(interviewId: number, expiresInDays: number) {
  return unwrap(api.POST("/api/interviews/{id}/share-links", { params: { path: { id: interviewId } }, body: { expiresInDays } }));
}

export function revokeShareLink(linkId: number) {
  return unwrap(api.DELETE("/api/share-links/{linkId}", { params: { path: { linkId } } }));
}

export function getPublicReport(token: string) {
  return unwrap(api.GET("/api/public/reports/{token}", { params: { path: { token } } }));
}
