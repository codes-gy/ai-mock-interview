"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { api, type Schemas } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";

type Ledger = Schemas["CreditLedgerResponse"];
type Entry = Schemas["LedgerEntryResponse"];

const TYPE_LABELS: Record<Entry["type"], string> = {
  GRANT: "가입 지급",
  PURCHASE: "충전",
  USE: "면접 사용",
  REFUND: "환불",
};

const REASON_LABELS: Record<NonNullable<Entry["reason"]>, string> = {
  SYSTEM_FAILURE: "시스템 오류",
  ABANDONED_WITHOUT_ANSWER: "답변 전 포기",
  EXPIRED_WITHOUT_ANSWER: "답변 전 만료",
};

const timeFormat = new Intl.DateTimeFormat("ko-KR", { dateStyle: "medium", timeStyle: "short", timeZone: "Asia/Seoul" });

type State = { kind: "loading" } | { kind: "ok"; ledger: Ledger } | { kind: "error"; message: string };

async function fetchLedger(): Promise<Ledger> {
  const { data, error } = await api.GET("/api/credits/ledger");
  if (!data) throw error;
  return data;
}

/** REQ-CRD-05 이용권 잔액과 원장 내역 (시간순) */
export function CreditsView() {
  return (
    <RequireAuth>
      {() => (
        <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-16">
          <header className="flex items-center justify-between gap-4">
            <h1 className="text-2xl font-bold">이용권</h1>
            <Link href="/dashboard" className="text-sm text-zinc-600 underline dark:text-zinc-400">
              대시보드
            </Link>
          </header>
          <CreditLedgerPanel />
        </main>
      )}
    </RequireAuth>
  );
}

function CreditLedgerPanel() {
  const [state, setState] = useState<State>({ kind: "loading" });
  const [attempt, setAttempt] = useState(0);

  useEffect(() => {
    let active = true;
    fetchLedger()
      .then((ledger) => active && setState({ kind: "ok", ledger }))
      .catch((e: unknown) => active && setState({ kind: "error", message: toUserMessage(e) }));
    return () => {
      active = false;
    };
  }, [attempt]);

  function retry() {
    setState({ kind: "loading" });
    setAttempt((n) => n + 1);
  }

  if (state.kind === "loading") return <p className="text-zinc-500">이용권 내역을 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    return (
      <div className="flex flex-col items-start gap-3">
        <p role="alert" className="text-red-600">
          {state.message}
        </p>
        <button
          type="button"
          onClick={retry}
          className="rounded-lg border border-zinc-300 px-3 py-1.5 text-sm hover:bg-zinc-50 dark:border-zinc-700 dark:hover:bg-zinc-900"
        >
          다시 시도
        </button>
      </div>
    );
  }

  const { balance, entries } = state.ledger;
  return (
    <>
      <section aria-label="이용권 잔액" className="rounded-xl border border-zinc-200 p-4 dark:border-zinc-800">
        <p className="text-sm text-zinc-500">남은 이용권</p>
        <p className="text-3xl font-bold">{balance}개</p>
      </section>
      {entries.length === 0 ? (
        <p className="text-zinc-500">아직 이용권 내역이 없습니다.</p>
      ) : (
        <table aria-label="이용권 내역" className="w-full text-left text-sm">
          <thead className="text-zinc-500">
            <tr>
              <th className="py-2 font-medium">시각</th>
              <th className="py-2 font-medium">유형</th>
              <th className="py-2 text-right font-medium">수량</th>
            </tr>
          </thead>
          <tbody>
            {entries.map((entry) => (
              <tr key={entry.id} className="border-t border-zinc-200 dark:border-zinc-800">
                <td className="py-2">{timeFormat.format(new Date(entry.createdAt))}</td>
                <td className="py-2">
                  {TYPE_LABELS[entry.type]}
                  {entry.reason && <span className="ml-2 text-zinc-500">({REASON_LABELS[entry.reason]})</span>}
                </td>
                <td className={`py-2 text-right font-semibold ${entry.amount < 0 ? "text-red-600" : "text-emerald-700"}`}>
                  {entry.amount > 0 ? `+${entry.amount}` : entry.amount}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
    </>
  );
}
