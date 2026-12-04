"use client";

import { useCallback, useEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import { subscribeUserEvents } from "@/lib/events";
import { getJobPosting, JOB_POSTING_RESOURCE, type JobPostingDetail } from "./api";

/** SSE를 쓸 수 없을 때 분석 중인 공고의 상태를 다시 읽는 간격 */
export const FALLBACK_POLL_MS = 3_000;

type State =
  | { kind: "loading" }
  | { kind: "ok"; posting: JobPostingDetail }
  | { kind: "error"; message: string; notFound: boolean };

/**
 * 공고 상세와 분석 상태. 분석 중이면 SSE로 변화를 기다리고, 이벤트가 오면 조회 API로 다시 읽는다 (ADR-012).
 * SSE 연결이 실패하면 분석이 끝날 때까지 조회 API를 주기적으로 부른다(대체 동작).
 */
export function useJobPosting(id: number) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [sseFailed, setSseFailed] = useState(false);
  // 값을 올리면 조회 API를 다시 부른다 (SSE 이벤트, 재연결, 대체 동작의 주기 조회)
  const [version, setVersion] = useState(0);
  const reload = useCallback(() => setVersion((v) => v + 1), []);

  useEffect(() => {
    let active = true;
    getJobPosting(id)
      .then((posting) => active && setState({ kind: "ok", posting }))
      .catch((e: unknown) => {
        if (!active) return;
        const notFound = (e as { code?: string } | undefined)?.code === "NOT_FOUND";
        setState({ kind: "error", message: toUserMessage(e), notFound });
      });
    return () => {
      active = false;
    };
  }, [id, version]);

  const pending = state.kind === "ok" && state.posting.analysisStatus === "PENDING";

  // 분석 중일 때만 이벤트를 듣는다
  useEffect(() => {
    if (!pending) return;
    const unsubscribe = subscribeUserEvents({
      onEvent: (event) => {
        if (event.resourceType === JOB_POSTING_RESOURCE && event.resourceId === id) reload();
      },
      onOpen: () => {
        setSseFailed(false);
        reload(); // 연결 전에 끝났을 수도 있다
      },
      onError: () => setSseFailed(true),
    });
    return unsubscribe;
  }, [pending, id, reload]);

  // 대체 동작: SSE가 안 되면 주기적으로 다시 읽는다
  useEffect(() => {
    if (!pending || !sseFailed) return;
    const timer = setInterval(() => reload(), FALLBACK_POLL_MS);
    return () => clearInterval(timer);
  }, [pending, sseFailed, reload]);

  return { state, reload, setPosting: (posting: JobPostingDetail) => setState({ kind: "ok", posting }) };
}
