"use client";

import { useChunkedText } from "@/lib/chunked-text";

/** 평가 피드백의 실시간 표시 (REQ-RT-01–03). 서버 evaluation.application.FeedbackStreamer의 이벤트. 키는 본 질문 번호 */
export const FEEDBACK_CHUNK = "feedback-chunk";
export const FEEDBACK_SNAPSHOT = "feedback-snapshot";

/** [enabled]인 동안 연결한다. [allShown]이면 조회 API로 피드백이 이미 다 보였으므로 늦게 온 조각을 무시한다 */
export function useFeedbackStream(interviewId: number, enabled: boolean, allShown: boolean) {
  return useChunkedText(interviewId, enabled, {
    chunkEvent: FEEDBACK_CHUNK,
    snapshotEvent: FEEDBACK_SNAPSHOT,
    keyOf: (data) => Number(data.seq),
    isShown: () => allShown,
  });
}
