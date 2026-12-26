/**
 * 백엔드 오류 응답(Problem Details)의 `code`를 화면 메시지로 바꾼다.
 * 코드 목록은 docs/02-architecture.md 3.5절과 백엔드 ErrorCode를 따른다.
 */
export const ERROR_MESSAGES = {
  VALIDATION_FAILED: "입력한 내용을 다시 확인해 주세요.",
  UNAUTHENTICATED: "로그인이 필요합니다.",
  CREDIT_INSUFFICIENT: "이용권이 부족합니다. 충전 후 다시 시도해 주세요.",
  PAYMENT_DECLINED: "결제가 거절되었습니다. 충전되지 않았으니 다시 시도해 주세요.",
  FORBIDDEN: "이 작업을 할 권한이 없습니다.",
  NOT_FOUND: "요청한 내용을 찾을 수 없습니다.",
  INVALID_STATE: "지금은 할 수 없는 작업입니다. 화면을 새로고침해 주세요.",
  DUPLICATE: "이미 처리된 요청입니다.",
  SHARE_EXPIRED: "만료되었거나 취소된 링크입니다.",
  RESUME_ORIGINAL_PURGED: "보관 기간이 지나 이력서 원본을 지웠습니다.",
  JOB_POSTING_FETCH_FAILED: "공고 페이지를 읽지 못했습니다. 공고 본문을 직접 붙여 넣어 주세요.",
  RATE_LIMITED: "요청이 너무 많습니다. 잠시 후 다시 시도해 주세요.",
  LLM_UNAVAILABLE: "AI 응답이 지연되고 있습니다. 잠시 후 다시 시도해 주세요.",
  PAYMENT_TIMEOUT: "결제 응답이 늦어 충전되지 않았습니다. 다시 시도해도 두 번 결제되지 않습니다.",
  INTERNAL_ERROR: "일시적인 오류가 발생했습니다.",
} as const;

export type ErrorCode = keyof typeof ERROR_MESSAGES;

export const NETWORK_ERROR_MESSAGE = "서버에 연결할 수 없습니다. 네트워크 상태를 확인해 주세요.";

export interface ProblemDetail {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  instance?: string;
}

/** 알 수 없는 오류 값에서 사용자에게 보여 줄 메시지를 고른다. */
export function toUserMessage(error: unknown): string {
  // 요청 한도는 종류가 여러 가지(하루 분석 횟수, 서비스 전체 사용량, 공고 읽기)라 서버가 알려 준 이유를 그대로 보여 준다
  if (isProblemDetail(error) && error.code === "RATE_LIMITED" && error.detail) return error.detail;
  if (isProblemDetail(error) && error.code && error.code in ERROR_MESSAGES) {
    return ERROR_MESSAGES[error.code as ErrorCode];
  }
  if (error instanceof TypeError) {
    return NETWORK_ERROR_MESSAGE; // fetch 실패(연결 거부, 오프라인)
  }
  return ERROR_MESSAGES.INTERNAL_ERROR;
}

function isProblemDetail(value: unknown): value is ProblemDetail {
  return typeof value === "object" && value !== null && "code" in value;
}
