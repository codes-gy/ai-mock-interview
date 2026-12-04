"use client";

import { useCallback, useEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import { subscribeUserEvents } from "@/lib/events";
import { getResume, RESUME_RESOURCE, type ResumeDetail } from "./api";

/** SSE를 쓸 수 없을 때 분석 중인 이력서의 상태를 다시 읽는 간격 */
export const FALLBACK_POLL_MS = 3_000;

type State =
  | { kind: "loading" }
  | { kind: "ok"; resume: ResumeDetail }
  | { kind: "error"; message: string; notFound: boolean };

/**
 * 이력서 상세와 분석 상태 (공고의 useJobPosting과 같은 방식, ADR-012).
 * [waiting]이면(경험 추출 중이거나 부족 역량 분석 중) SSE로 변화를 기다리고, 이벤트가 오면 다시 읽는다.
 * SSE가 실패하면 조회 API를 주기적으로 부른다. [version]이 바뀌면 부족 역량 결과도 다시 읽도록 화면에 알린다.
 */
export function useResume(id: number, gapPending: boolean) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [sseFailed, setSseFailed] = useState(false);
  const [version, setVersion] = useState(0);
  const reload = useCallback(() => setVersion((v) => v + 1), []);

  useEffect(() => {
    let active = true;
    getResume(id)
      .then((resume) => active && setState({ kind: "ok", resume }))
      .catch((e: unknown) => {
        if (!active) return;
        const notFound = (e as { code?: string } | undefined)?.code === "NOT_FOUND";
        setState({ kind: "error", message: toUserMessage(e), notFound });
      });
    return () => {
      active = false;
    };
  }, [id, version]);

  const waiting = (state.kind === "ok" && state.resume.analysisStatus === "PENDING") || gapPending;

  useEffect(() => {
    if (!waiting) return;
    return subscribeUserEvents({
      onEvent: (event) => {
        if (event.resourceType === RESUME_RESOURCE && event.resourceId === id) reload();
      },
      onOpen: () => {
        setSseFailed(false);
        reload(); // 연결 전에 끝났을 수도 있다
      },
      onError: () => setSseFailed(true),
    });
  }, [waiting, id, reload]);

  useEffect(() => {
    if (!waiting || !sseFailed) return;
    const timer = setInterval(() => reload(), FALLBACK_POLL_MS);
    return () => clearInterval(timer);
  }, [waiting, sseFailed, reload]);

  return { state, version, reload, setResume: (resume: ResumeDetail) => setState({ kind: "ok", resume }) };
}
