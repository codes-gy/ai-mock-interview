import type { InterviewSummary } from "./api";

/** 면접 상태를 화면에 보일 이름 */
export const STATUS_LABEL: Record<InterviewSummary["status"], string> = {
  READY: "준비",
  IN_PROGRESS: "진행 중",
  COMPLETED: "평가 중",
  EVALUATED: "평가 완료",
  EVAL_FAILED: "평가 실패",
  ABANDONED: "포기",
  EXPIRED: "만료",
  FAILED: "실패",
};
