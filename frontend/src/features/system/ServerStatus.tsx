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
      className="flex justify-center text-sm text-zinc-500"
    >
      {state.kind === "loading" && <p>서버 상태를 확인하고 있습니다…</p>}
      {state.kind === "ok" && (
        <p>
          <span className="inline-flex items-center gap-1.5 font-semibold text-good"><span aria-hidden="true" className="size-2 rounded-full bg-good" />서버 연결됨</span>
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
            className="rounded-xl bg-white font-medium ring-1 ring-zinc-200 hover:bg-zinc-50 dark:bg-zinc-800 dark:ring-zinc-700 dark:hover:bg-zinc-700 px-3 py-1.5"
          >
            다시 시도
          </button>
        </div>
      )}
    </section>
  );
}
