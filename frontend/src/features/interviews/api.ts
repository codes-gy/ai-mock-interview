import { api, type Schemas } from "@/lib/api/client";

export type InterviewView = Schemas["InterviewView"];
export type CurrentQuestion = Schemas["CurrentQuestionView"];
export type InterviewSummary = Schemas["InterviewSummary"];
export type AnswerAccepted = Schemas["AnswerAccepted"];

/** SSE 이벤트의 resourceType (백엔드 interview.application.INTERVIEW_RESOURCE) */
export const INTERVIEW_RESOURCE = "INTERVIEW";

/** 기획서 7장 정책 값. 화면 안내와 입력 검증용이고 판단은 서버가 다시 한다 */
export const QUESTION_COUNT_MIN = 3;
export const QUESTION_COUNT_MAX = 10;
export const QUESTION_COUNT_DEFAULT = 5;
export const ANSWER_MAX_LENGTH = 3_000;

async function unwrap<T>(call: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await call;
  if (response.ok) return data as T;
  throw error ?? new Error(`HTTP ${response.status}`);
}

/** [resumeId]가 있으면 이력서 경험 기반과 부족 역량 질문을 섞는다 (REQ-RES-04). 없으면 보내지 않는다 */
export function startInterview(jobPostingId: number, questionCount: number, resumeId?: number) {
  const body = resumeId === undefined ? { jobPostingId, questionCount } : { jobPostingId, questionCount, resumeId };
  return unwrap(api.POST("/api/interviews", { body }));
}

export function listInterviews() {
  return unwrap(api.GET("/api/interviews"));
}

export function getInterview(id: number) {
  return unwrap(api.GET("/api/interviews/{id}", { params: { path: { id } } }));
}

/** 같은 답변을 다시 보낼 때(재시도)는 같은 [idempotencyKey]를 쓴다. 서버가 한 번만 처리한다 (REQ-ITV-05) */
export function submitAnswer(id: number, questionId: number, text: string, idempotencyKey: string) {
  return unwrap(
    api.POST("/api/interviews/{id}/answers", {
      params: { path: { id }, header: { "Idempotency-Key": idempotencyKey } },
      body: { questionId, text },
    }),
  );
}

export function abandonInterview(id: number) {
  return unwrap(api.POST("/api/interviews/{id}/abandon", { params: { path: { id } } }));
}

/** 글자 수: 이모지 같은 보조 평면 문자도 한 글자 (서버와 같은 기준) */
export function countChars(text: string): number {
  return Array.from(text).length;
}
