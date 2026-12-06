"use client";

import Link from "next/link";
import { useCallback, useEffect, useRef, useState } from "react";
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
  ADMIN_GRANT: "운영자 지급",
  ADMIN_REVOKE: "운영자 회수",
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

/** 충전 묶음 (기획서 7장). 서버도 같은 값만 허용한다 */
export const PURCHASE_BUNDLES = [5, 10, 30] as const;

function newIdempotencyKey(): string {
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

async function requestPurchase(bundle: number, idempotencyKey: string) {
  const { data, error } = await api.POST("/api/credits/purchases", {
    params: { header: { "Idempotency-Key": idempotencyKey } },
    body: { bundle },
  });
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
            <h1 className="font-serif text-3xl font-bold tracking-tight">이용권</h1>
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

  // 충전 뒤에는 "불러오는 중"으로 바꾸지 않고 내역만 새로 읽는다
  const refresh = useCallback(async () => {
    try {
      setState({ kind: "ok", ledger: await fetchLedger() });
    } catch (e) {
      setState({ kind: "error", message: toUserMessage(e) });
    }
  }, []);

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
      <section aria-label="이용권 잔액" className="border-t border-zinc-300 pt-5 dark:border-zinc-700">
        <p className="text-sm text-zinc-500">남은 이용권</p>
        <p className="text-3xl font-bold">{balance}개</p>
      </section>
      <PurchasePanel onCharged={refresh} />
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
                  {entry.note && <span className="ml-2 text-zinc-500">({entry.note})</span>}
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

type PurchaseState =
  | { kind: "idle" }
  | { kind: "paying" }
  | { kind: "done"; bundle: number }
  | { kind: "failed"; message: string };

/**
 * REQ-CRD-02 모의 결제 충전. 결제 한 건에 멱등 키 하나를 쓴다.
 * - 결제 중에는 버튼을 막고, 빠르게 두 번 눌러도 요청은 한 번이다
 * - 시간 초과나 네트워크 오류 뒤 다시 누르면 같은 키로 보낸다(서버가 한 번만 충전)
 * - 승인, 거절 뒤나 묶음을 바꾸면 새 키를 쓴다
 */
function PurchasePanel({ onCharged }: { onCharged: () => Promise<void> }) {
  const [bundle, setBundle] = useState<number>(PURCHASE_BUNDLES[0]);
  const [state, setState] = useState<PurchaseState>({ kind: "idle" });
  const keyRef = useRef<string | null>(null);
  const payingRef = useRef(false);

  function choose(next: number) {
    setBundle(next);
    keyRef.current = null; // 다른 결제다
  }

  async function purchase() {
    if (payingRef.current) return;
    payingRef.current = true;
    keyRef.current ??= newIdempotencyKey();
    setState({ kind: "paying" });
    try {
      const result = await requestPurchase(bundle, keyRef.current);
      keyRef.current = null;
      await onCharged();
      setState({ kind: "done", bundle: result.bundle });
    } catch (e) {
      const code = (e as { code?: string } | undefined)?.code;
      // 결과를 확실히 아는 실패(거절, 입력 오류)면 다음 시도는 새 결제다. 시간 초과와 네트워크 오류는 같은 키로 재시도한다
      if (code !== "PAYMENT_TIMEOUT" && !(e instanceof TypeError)) keyRef.current = null;
      setState({ kind: "failed", message: toUserMessage(e) });
    } finally {
      payingRef.current = false;
    }
  }

  const paying = state.kind === "paying";
  return (
    <section aria-label="이용권 충전" className="flex flex-col gap-3 border-t border-zinc-300 pt-5 dark:border-zinc-700">
      <h2 className="font-semibold">이용권 충전</h2>
      <div role="radiogroup" aria-label="충전 묶음" className="flex gap-2">
        {PURCHASE_BUNDLES.map((size) => (
          <label
            key={size}
            className="flex cursor-pointer items-center gap-2 rounded-lg border border-zinc-300 px-3 py-1.5 text-sm has-[:checked]:border-zinc-900 dark:border-zinc-700 dark:has-[:checked]:border-zinc-100"
          >
            <input
              type="radio"
              name="bundle"
              value={size}
              checked={bundle === size}
              disabled={paying}
              onChange={() => choose(size)}
            />
            {size}개
          </label>
        ))}
      </div>
      <div className="flex items-center gap-3">
        <button
          type="button"
          onClick={() => void purchase()}
          disabled={paying}
          className="rounded-lg bg-zinc-900 px-4 py-2 text-sm font-semibold text-white disabled:opacity-60 dark:bg-zinc-100 dark:text-zinc-900"
        >
          {paying ? "결제 중…" : "충전하기"}
        </button>
        <p className="text-xs text-zinc-500">모의 결제입니다. 실제로 돈이 나가지 않습니다.</p>
      </div>
      {state.kind === "done" && (
        <p role="status" className="text-sm text-emerald-700">
          이용권 {state.bundle}개를 충전했습니다.
        </p>
      )}
      {state.kind === "failed" && (
        <p role="alert" className="text-sm text-red-600">
          {state.message}
        </p>
      )}
    </section>
  );
}
