"use client";

import Link from "next/link";
import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { api, type Schemas } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";
import { AdminCredits } from "./AdminCredits";

export type AdminMetrics = Schemas["AdminMetricsView"];

export const ADMIN_MESSAGES = {
  forbidden: "운영자만 볼 수 있는 화면입니다.",
  costNote: "추정 비용은 모델별 기본 단가(입력, 출력)로 계산한 값이며 캐시와 배치 할인은 반영하지 않습니다. 단가가 없는 모델(가짜 LLM)은 0원입니다.",
  noRuns: "이 기간에 실행된 파기 작업이 없습니다.",
  noInjections: "이 기간에 탐지된 인젝션이 없습니다.",
} as const;

async function getMetrics(from: string, to: string): Promise<AdminMetrics> {
  const query: { from?: string; to?: string } = {};
  if (from) query.from = from;
  if (to) query.to = to;
  const { data, error, response } = await api.GET("/api/admin/metrics", { params: { query } });
  if (response.ok) return data as AdminMetrics;
  throw error ?? new Error(`HTTP ${response.status}`);
}

const usd = (v: number) => `$${Number(v).toFixed(4)}`;

/** 운영 대시보드 (/admin, REQ-ADM-01~04). 운영자가 아니면 안내만 보여 주고, 판단은 서버(403)가 한다 */
export function AdminDashboard() {
  return (
    <RequireAuth>
      {(me) =>
        me.role === "ADMIN" ? (
          <MetricsContent />
        ) : (
          <main className="mx-auto w-full max-w-3xl px-4 py-12">
            <p role="alert" className="text-red-600">
              {ADMIN_MESSAGES.forbidden}
            </p>
          </main>
        )
      }
    </RequireAuth>
  );
}

function MetricsContent() {
  const [from, setFrom] = useState("");
  const [to, setTo] = useState("");
  const [metrics, setMetrics] = useState<AdminMetrics | null>(null);
  const [error, setError] = useState<string | null>(null);
  const fromId = useId();
  const toId = useId();

  const load = useCallback((f: string, t: string) => {
    getMetrics(f, t)
      .then((m) => {
        setError(null);
        setMetrics(m);
      })
      .catch((e: unknown) => {
        const code = (e as { code?: string } | undefined)?.code;
        setError(code === "FORBIDDEN" ? ADMIN_MESSAGES.forbidden : toUserMessage(e));
      });
  }, []);

  useEffect(() => load("", ""), [load]);

  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    load(from, to);
  }

  return (
    <main className="mx-auto flex w-full max-w-5xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-2">
        <Link href="/dashboard" className="text-sm text-zinc-500 underline">
          대시보드
        </Link>
        <h1 className="font-serif text-3xl font-bold tracking-tight">운영 대시보드</h1>
      </header>

      <form onSubmit={onSubmit} className="flex flex-wrap items-end gap-3 text-sm">
        <div className="flex flex-col gap-1">
          <label htmlFor={fromId}>시작 날짜</label>
          <input id={fromId} type="date" value={from} onChange={(e) => setFrom(e.target.value)} className="rounded border border-zinc-300 p-1.5 dark:border-zinc-700 dark:bg-zinc-900" />
        </div>
        <div className="flex flex-col gap-1">
          <label htmlFor={toId}>끝 날짜</label>
          <input id={toId} type="date" value={to} onChange={(e) => setTo(e.target.value)} className="rounded border border-zinc-300 p-1.5 dark:border-zinc-700 dark:bg-zinc-900" />
        </div>
        <button type="submit" className="rounded-lg bg-zinc-900 px-3 py-2 font-semibold text-white dark:bg-zinc-100 dark:text-zinc-900">
          조회
        </button>
        <p className="text-zinc-500">비워 두면 오늘까지 7일, 최대 92일 (한국 시간)</p>
      </form>

      {error && (
        <p role="alert" className="text-red-600">
          {error}
        </p>
      )}
      {metrics && <Metrics metrics={metrics} />}
      <AdminCredits />
    </main>
  );
}

function Metrics({ metrics }: { metrics: AdminMetrics }) {
  const t = metrics.totals;
  return (
    <>
      <section aria-label="기간 합계" className="grid grid-cols-2 gap-3 sm:grid-cols-4">
        <Stat label="가입자" value={t.signups} />
        <Stat label="면접 시작" value={t.interviewsStarted} />
        <Stat label="면접 완료" value={t.interviewsCompleted} />
        <Stat label="면접 실패" value={t.interviewsFailed} />
        <Stat label="LLM 호출" value={t.llmCalls} />
        <Stat label="LLM 오류율" value={`${Number(t.llmErrorRatePercent).toFixed(2)}%`} />
        <Stat label="추정 비용" value={usd(t.estimatedCostUsd)} />
        <Stat label="인젝션 탐지" value={t.injectionDetections} />
      </section>

      {/* 좁은 화면에서는 칸이 겹치지 않도록 표가 최소 너비를 유지하고 가로로 스크롤된다 */}
      <section className="overflow-x-auto" tabIndex={0} aria-label="일별 지표 표 (가로 스크롤)">
        <table className="w-full min-w-[760px] whitespace-nowrap text-left text-sm">
          <caption className="text-left font-semibold">
            일별 지표 ({metrics.from} – {metrics.to}, {metrics.timeZone})
          </caption>
          <thead>
            <tr className="text-zinc-500">
              {["날짜", "가입", "시작", "완료", "실패", "LLM 호출", "오류율", "입력 토큰", "출력 토큰", "추정 비용", "평균 지연", "인젝션"].map((h) => (
                <th key={h} scope="col" className="pr-3">
                  {h}
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {metrics.days.map((d) => (
              <tr key={d.date}>
                <th scope="row" className="pr-3">
                  {d.date}
                </th>
                <td>{d.signups}</td>
                <td>{d.interviewsStarted}</td>
                <td>{d.interviewsCompleted}</td>
                <td>{d.interviewsFailed}</td>
                <td>{d.llmCalls}</td>
                <td>{Number(d.llmErrorRatePercent).toFixed(2)}%</td>
                <td>{d.inputTokens.toLocaleString("ko-KR")}</td>
                <td>{d.outputTokens.toLocaleString("ko-KR")}</td>
                <td>{usd(d.estimatedCostUsd)}</td>
                <td>{Number(d.averageLatencyMs).toFixed(1)}ms</td>
                <td>{d.injectionDetections}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      <section className="flex flex-col gap-2 text-sm">
        <table className="w-full text-left">
          <caption className="text-left font-semibold">모델별 사용량</caption>
          <thead>
            <tr className="text-zinc-500">
              <th scope="col">모델</th>
              <th scope="col">호출</th>
              <th scope="col">입력 토큰</th>
              <th scope="col">출력 토큰</th>
              <th scope="col">추정 비용</th>
            </tr>
          </thead>
          <tbody>
            {metrics.llmByModel.map((m) => (
              <tr key={m.model}>
                <th scope="row">{m.model}</th>
                <td>{m.calls}</td>
                <td>{m.inputTokens.toLocaleString("ko-KR")}</td>
                <td>{m.outputTokens.toLocaleString("ko-KR")}</td>
                <td>{m.priced ? usd(m.estimatedCostUsd) : "단가 없음"}</td>
              </tr>
            ))}
          </tbody>
        </table>
        <p className="text-zinc-500">
          {ADMIN_MESSAGES.costNote} 단가 출처:{" "}
          <a href={metrics.pricingSource} className="underline" rel="noreferrer" target="_blank">
            Anthropic 가격 문서
          </a>
          {metrics.pricingCheckedOn ? ` (${metrics.pricingCheckedOn} 확인)` : ""}
        </p>
      </section>

      <section className="text-sm">
        <table className="w-full text-left">
          <caption className="text-left font-semibold">채점 프롬프트 버전별 평균 점수</caption>
          <thead>
            <tr className="text-zinc-500">
              <th scope="col">버전</th>
              <th scope="col">평가 수</th>
              <th scope="col">평균 총점</th>
            </tr>
          </thead>
          <tbody>
            {metrics.promptVersionScores.map((p) => (
              <tr key={p.promptVersion}>
                <th scope="row">{p.promptVersion === "none" ? "LLM 미사용(모두 건너뜀)" : p.promptVersion}</th>
                <td>{p.evaluations}</td>
                <td>{Number(p.averageTotalScore).toFixed(2)}</td>
              </tr>
            ))}
          </tbody>
        </table>
      </section>

      <section className="grid gap-4 text-sm sm:grid-cols-2">
        <table className="w-full text-left">
          <caption className="text-left font-semibold">인젝션 탐지 (출처별)</caption>
          <tbody>
            {metrics.injectionBySource.length === 0 && (
              <tr>
                <td className="text-zinc-500">{ADMIN_MESSAGES.noInjections}</td>
              </tr>
            )}
            {metrics.injectionBySource.map((s) => (
              <tr key={s.source}>
                <th scope="row">{s.source}</th>
                <td>{s.count}건</td>
              </tr>
            ))}
          </tbody>
        </table>
        <div>
          <table className="w-full text-left">
            <caption className="text-left font-semibold">파기 작업</caption>
            <thead>
              <tr className="text-zinc-500">
                <th scope="col">시작</th>
                <th scope="col">방식</th>
                <th scope="col">대상</th>
                <th scope="col">파기</th>
              </tr>
            </thead>
            <tbody>
              {metrics.purgeRuns.map((r) => (
                <tr key={r.startedAt}>
                  <th scope="row">{new Date(r.startedAt).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" })}</th>
                  <td>{r.trigger === "MANUAL" ? "수동" : "예약"}</td>
                  <td>{r.targetCount}</td>
                  <td>{r.deletedCount}</td>
                </tr>
              ))}
            </tbody>
          </table>
          {metrics.purgeRuns.length === 0 && <p className="text-zinc-500">{ADMIN_MESSAGES.noRuns}</p>}
        </div>
      </section>
    </>
  );
}

function Stat({ label, value }: { label: string; value: string | number }) {
  return (
    <div className="rounded-xl border border-zinc-200 p-3 dark:border-zinc-800">
      <p className="text-xs text-zinc-500">{label}</p>
      <p className="text-lg font-semibold" aria-label={label}>
        {value}
      </p>
    </div>
  );
}
