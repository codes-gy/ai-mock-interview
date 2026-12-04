"use client";

import { useCallback, useEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import { subscribeUserEvents } from "@/lib/events";
import { getInterview, INTERVIEW_RESOURCE, type InterviewView } from "./api";

/** SSE를 쓸 수 없을 때 생성 중인 질문을 다시 읽는 간격 */
export const FALLBACK_POLL_MS = 3_000;

type State =
  | { kind: "loading" }
  | { kind: "ok"; interview: InterviewView }
  | { kind: "error"; message: string; notFound: boolean };

/**
 * 면접 상태 (이어하기, REQ-ITV-06). 서버에 있는 상태가 기준이라 새로고침해도 같은 질문과 남은 시간으로 돌아온다.
 * 질문이나 꼬리 질문을 만드는 중이면 SSE로 변화를 기다리고, 이벤트가 오면 조회 API로 다시 읽는다 (ADR-012).
 * SSE 연결이 실패하면 조회 API를 주기적으로 부른다.
 */
export function useInterview(id: number) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [sseFailed, setSseFailed] = useState(false);
  const [version, setVersion] = useState(0);
  const reload = useCallback(() => setVersion((v) => v + 1), []);

  useEffect(() => {
    let active = true;
    getInterview(id)
      .then((interview) => active && setState({ kind: "ok", interview }))
      .catch((e: unknown) => {
        if (!active) return;
        const notFound = (e as { code?: string } | undefined)?.code === "NOT_FOUND";
        setState({ kind: "error", message: toUserMessage(e), notFound });
      });
    return () => {
      active = false;
    };
  }, [id, version]);

  const waiting =
    state.kind === "ok" && (state.interview.step === "GENERATING_QUESTIONS" || state.interview.step === "GENERATING_FOLLOW_UP");

  useEffect(() => {
    if (!waiting) return;
    const unsubscribe = subscribeUserEvents({
      onEvent: (event) => {
        if (event.resourceType === INTERVIEW_RESOURCE && event.resourceId === id) reload();
      },
      onOpen: () => {
        setSseFailed(false);
        reload(); // 연결 전에 끝났을 수도 있다
      },
      onError: () => setSseFailed(true),
    });
    return unsubscribe;
  }, [waiting, id, reload]);

  useEffect(() => {
    if (!waiting || !sseFailed) return;
    const timer = setInterval(() => reload(), FALLBACK_POLL_MS);
    return () => clearInterval(timer);
  }, [waiting, sseFailed, reload]);

  const setInterview = useCallback((interview: InterviewView) => setState({ kind: "ok", interview }), []);
  return { state, reload, setInterview };
}
