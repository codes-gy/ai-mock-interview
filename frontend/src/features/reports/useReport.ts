"use client";

import { useCallback, useEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import { subscribeUserEvents } from "@/lib/events";
import { getReport, type Report, REPORT_RESOURCE } from "./api";

/** SSE를 쓸 수 없을 때 평가 중인 리포트를 다시 읽는 간격 */
export const FALLBACK_POLL_MS = 3_000;

type State =
  | { kind: "loading" }
  | { kind: "ok"; report: Report }
  | { kind: "error"; message: string; code?: string };

/**
 * 리포트와 평가 상태 (REQ-EVAL-04, 05). 평가 중이면 SSE로 변화를 기다리고, 이벤트가 오면 조회 API로 다시 읽는다 (ADR-012).
 * SSE 연결이 실패하면 조회 API를 주기적으로 부른다.
 */
export function useReport(id: number) {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [sseFailed, setSseFailed] = useState(false);
  const [version, setVersion] = useState(0);
  const reload = useCallback(() => setVersion((v) => v + 1), []);

  useEffect(() => {
    let active = true;
    getReport(id)
      .then((report) => active && setState({ kind: "ok", report }))
      .catch((e: unknown) => {
        if (!active) return;
        setState({ kind: "error", message: toUserMessage(e), code: (e as { code?: string } | undefined)?.code });
      });
    return () => {
      active = false;
    };
  }, [id, version]);

  // 평가 준비 중(평가가 아직 만들어지지 않음, Issue #53)과 채점 중에는 변화를 기다린다
  const pending = state.kind === "ok" && (state.report.status === "PENDING" || state.report.status === "PREPARING");

  useEffect(() => {
    if (!pending) return;
    const unsubscribe = subscribeUserEvents({
      onEvent: (event) => {
        if (event.resourceType === REPORT_RESOURCE && event.resourceId === id) reload();
      },
      onOpen: () => {
        setSseFailed(false);
        reload(); // 연결 전에 끝났을 수도 있다
      },
      onError: () => setSseFailed(true),
    });
    return unsubscribe;
  }, [pending, id, reload]);

  useEffect(() => {
    if (!pending || !sseFailed) return;
    const timer = setInterval(() => reload(), FALLBACK_POLL_MS);
    return () => clearInterval(timer);
  }, [pending, sseFailed, reload]);

  return { state, reload };
}
