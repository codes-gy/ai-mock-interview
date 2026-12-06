"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import { getPublicReport, type PublicReport } from "./api";
import { ReportBody } from "./ReportPage";

export const SHARED_MESSAGES = {
  notFound: "링크를 찾을 수 없습니다. 주소를 다시 확인해 주세요.",
  gone: "만료되었거나 취소된 링크입니다. 리포트를 보려면 공유한 사람에게 새 링크를 요청하세요.",
} as const;

type State = { kind: "loading" } | { kind: "ok"; report: PublicReport } | { kind: "error"; message: string };

/** /share/[token] 경로에서 토큰을 읽는다 */
export function SharedReportRoute() {
  const params = useParams<{ token: string }>();
  return <SharedReport token={params.token} />;
}

/** 공유 리포트 (REQ-SHR-02, 03). 로그인하지 않고 본다. 만료나 취소(410)와 없는 링크(404)를 안내한다 */
export function SharedReport({ token }: { token: string }) {
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    getPublicReport(token)
      .then((report) => active && setState({ kind: "ok", report }))
      .catch((e: unknown) => {
        if (!active) return;
        const code = (e as { code?: string } | undefined)?.code;
        const message = code === "SHARE_EXPIRED" ? SHARED_MESSAGES.gone : code === "NOT_FOUND" ? SHARED_MESSAGES.notFound : toUserMessage(e);
        setState({ kind: "error", message });
      });
    return () => {
      active = false;
    };
  }, [token]);

  return (
    <main className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-8 px-5 py-12 sm:px-8">
      <header className="flex flex-col gap-2">
        <h1 className="font-serif text-3xl font-bold tracking-tight">공유된 면접 리포트</h1>
        {state.kind === "ok" && (
          <p className="text-sm text-zinc-500">
            {new Date(state.report.expiresAt).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" })}까지 볼 수 있습니다. 답변 속 개인정보는 가려져 있습니다.
          </p>
        )}
      </header>
      {state.kind === "loading" && <p className="text-zinc-500">리포트를 불러오고 있습니다…</p>}
      {state.kind === "error" && (
        <div className="flex flex-col gap-2">
          <p role="alert" className="text-red-600">
            {state.message}
          </p>
          <Link href="/" className="text-sm underline">
            AI 모의면접 소개
          </Link>
        </div>
      )}
      {state.kind === "ok" && <ReportBody report={state.report} />}
    </main>
  );
}
