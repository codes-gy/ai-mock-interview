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
