"use client";

import { interviewStreamPath, useChunkedText } from "@/lib/chunked-text";

/** 질문과 꼬리 질문의 실시간 표시 (REQ-RT-01–03). 서버 interview.application.QuestionStreamer의 이벤트 */
export const QUESTION_CHUNK = "question-chunk";
export const QUESTION_SNAPSHOT = "question-snapshot";
export const questionStreamPath = interviewStreamPath;

/** [enabled](면접 진행 중)인 동안 연결한다. [shownQuestionId]는 조회 API로 이미 화면에 다 보인 질문이다 */
export function useQuestionStream(interviewId: number, enabled: boolean, shownQuestionId: number | null) {
  return useChunkedText(interviewId, enabled, {
    chunkEvent: QUESTION_CHUNK,
    snapshotEvent: QUESTION_SNAPSHOT,
    keyOf: (data) => Number(data.questionId),
    isShown: (key) => key === shownQuestionId,
  });
}
