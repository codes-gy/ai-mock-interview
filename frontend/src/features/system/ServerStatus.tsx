"use client";

import { useCallback, useEffect, useState } from "react";
import { api, type Schemas } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";

type State =
  | { kind: "loading" }
  | { kind: "ok"; info: Schemas["SystemInfoResponse"] }
  | { kind: "error"; message: string };

const LLM_LABEL: Record<string, string> = {
  fake: "데모 모드 (가짜 AI)",
  real: "실제 AI",
};

/** 백엔드 연결 상태와 LLM 동작 방식을 보여 준다. 화면 상태는 확인 중에서 연결됨 또는 연결 실패(다시 시도)로 바뀐다. */
export function ServerStatus() {
  const [state, setState] = useState<State>({ kind: "loading" });

  const load = useCallback(async () => {
    setState({ kind: "loading" });
    try {
      const { data, error } = await api.GET("/api/system/info");
      if (data) {
        setState({ kind: "ok", info: data });
      } else {
        setState({ kind: "error", message: toUserMessage(error) });
      }
    } catch (e) {
      setState({ kind: "error", message: toUserMessage(e) });
    }
  }, []);

  useEffect(() => {
    // 마운트 시 한 번 서버 상태를 확인한다.
    // eslint-disable-next-line react-hooks/set-state-in-effect
    void load();
  }, [load]);

  return (
    <section
      aria-label="서버 상태"
      aria-live="polite"
      className="rounded-xl border border-zinc-200 p-4 text-sm dark:border-zinc-800"
    >
      {state.kind === "loading" && <p>서버 상태를 확인하고 있습니다…</p>}
      {state.kind === "ok" && (
        <p>
          <span className="font-semibold text-emerald-600">서버 연결됨</span>
          {", "}v{state.info.version}
          {", "}
          {LLM_LABEL[state.info.llmProvider] ?? state.info.llmProvider}
        </p>
      )}
      {state.kind === "error" && (
        <div role="alert" className="flex items-center justify-between gap-4">
          <p className="text-red-600">{state.message}</p>
          <button
            type="button"
            onClick={() => void load()}
            className="rounded-lg border border-zinc-300 px-3 py-1.5 hover:bg-zinc-50 dark:border-zinc-700 dark:hover:bg-zinc-900"
          >
            다시 시도
          </button>
        </div>
      )}
    </section>
  );
}
