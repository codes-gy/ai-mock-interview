"use client";

import { Activity, AlertTriangle, Bot, CalendarRange, CheckCircle2, CircleDollarSign, PlayCircle, ShieldAlert, Trash2, UserPlus, XCircle } from "lucide-react";
import { type FormEvent, useCallback, useEffect, useId, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { BackLink } from "@/features/layout/BackLink";
import { Page } from "@/features/layout/Page";
import { api, type Schemas } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";
import { buttonClass, cx } from "@/lib/ui";
import { AdminCredits } from "./AdminCredits";
import { DailyInterviewsChart } from "./DailyInterviewsChart";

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
const INPUT = "rounded-xl border border-zinc-200 bg-zinc-50 px-3 py-2 text-sm focus:border-primary focus:bg-white focus:outline-none dark:border-zinc-700 dark:bg-zinc-900";

/** 운영 대시보드 (/admin, REQ-ADM-01~04). 운영자가 아니면 안내만 보여 주고, 판단은 서버(403)가 한다 */
export function AdminDashboard() {
  return (
    <RequireAuth>
      {(me) =>
        me.role === "ADMIN" ? (
          <MetricsContent />
        ) : (
          <Page>
            <p role="alert" className="text-red-600">
              {ADMIN_MESSAGES.forbidden}
            </p>
          </Page>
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
    <Page>
      <header className="flex flex-col gap-5 border-b border-line pb-5 lg:flex-row lg:items-end lg:justify-between">
        <div className="flex flex-col gap-1">
          <BackLink href="/dashboard">대시보드</BackLink>
          <h1 className="text-2xl font-bold tracking-tight lg:text-[1.75rem]">운영 대시보드</h1>
          {metrics && (
            <p className="flex items-center gap-1.5 text-sm text-muted">
              <CalendarRange aria-hidden="true" className="size-4" />
              {metrics.from} ~ {metrics.to} ({metrics.timeZone})
            </p>
          )}
        </div>
        <form onSubmit={onSubmit} className="card flex flex-wrap items-end gap-3 p-4">
          <div className="flex flex-col gap-1">
            <label htmlFor={fromId} className="text-xs font-semibold text-muted">
              시작 날짜
            </label>
            <input id={fromId} type="date" value={from} onChange={(e) => setFrom(e.target.value)} className={INPUT} />
          </div>
          <div className="flex flex-col gap-1">
            <label htmlFor={toId} className="text-xs font-semibold text-muted">
              끝 날짜
            </label>
            <input id={toId} type="date" value={to} onChange={(e) => setTo(e.target.value)} className={INPUT} />
          </div>
          <button type="submit" className={buttonClass("primary", "sm", "py-2.5")}>
            조회
          </button>
          <p className="w-full text-xs text-muted">비워 두면 오늘까지 7일, 최대 92일 (한국 시간)</p>
        </form>
      </header>

      {error && (
        <p role="alert" className="text-red-600">
          {error}
        </p>
      )}
      {metrics && <Metrics metrics={metrics} />}
      <AdminCredits />
    </Page>
  );
}

function Metrics({ metrics }: { metrics: AdminMetrics }) {
  const t = metrics.totals;
  const completionRate = t.interviewsStarted > 0 ? (t.interviewsCompleted / t.interviewsStarted) * 100 : null;
  const errorRate = Number(t.llmErrorRatePercent);
  return (
    <>
      <section aria-label="기간 합계" className="grid grid-cols-2 gap-3 md:grid-cols-4 2xl:grid-cols-8">
        <Stat icon={UserPlus} label="가입자" value={t.signups} />
        <Stat icon={PlayCircle} label="면접 시작" value={t.interviewsStarted} />
        <Stat icon={CheckCircle2} label="면접 완료" value={t.interviewsCompleted} note={completionRate === null ? undefined : `완료율 ${completionRate.toFixed(0)}%`} />
        <Stat icon={XCircle} label="면접 실패" value={t.interviewsFailed} warn={t.interviewsFailed > 0} />
        <Stat icon={Bot} label="LLM 호출" value={t.llmCalls} />
        <Stat icon={Activity} label="LLM 오류율" value={`${errorRate.toFixed(2)}%`} warn={errorRate > 0} />
        <Stat icon={CircleDollarSign} label="추정 비용" value={usd(t.estimatedCostUsd)} />
        <Stat icon={ShieldAlert} label="인젝션 탐지" value={t.injectionDetections} warn={t.injectionDetections > 0} />
      </section>

      {/* 아주 넓은 화면에서는 그래프와 일별 표를 나란히 둔다 */}
      <div className="grid grid-cols-[minmax(0,1fr)] items-start gap-6 2xl:grid-cols-[minmax(0,2fr)_minmax(0,3fr)]">
        <Card title="일별 면접">
          <DailyInterviewsChart days={metrics.days} />
        </Card>

        <Card title="일별 지표">
          {/* 좁은 화면에서는 칸이 겹치지 않도록 표가 최소 너비를 유지하고 가로로 스크롤된다 */}
          <section className="overflow-x-auto rounded-xl ring-1 ring-line" tabIndex={0} aria-label="일별 지표 표 (가로 스크롤)">
            <table className="data-table w-full min-w-[760px] text-left text-sm tabular-nums">
              <caption className="sr-only">
                일별 지표 ({metrics.from} – {metrics.to}, {metrics.timeZone})
              </caption>
              <thead>
                <tr>
                  {["날짜", "가입", "시작", "완료", "실패", "LLM 호출", "오류율", "입력 토큰", "출력 토큰", "추정 비용", "평균 지연", "인젝션"].map((h) => (
                    <th key={h} scope="col">
                      {h}
                    </th>
                  ))}
                </tr>
              </thead>
              <tbody>
                {metrics.days.map((d) => (
                  <tr key={d.date}>
                    <th scope="row">{d.date}</th>
                    <td>{d.signups}</td>
                    <td>{d.interviewsStarted}</td>
                    <td>{d.interviewsCompleted}</td>
                    <td className={d.interviewsFailed > 0 ? "font-semibold text-red-600" : undefined}>{d.interviewsFailed}</td>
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
        </Card>
      </div>

      <div className="grid grid-cols-[minmax(0,1fr)] gap-6 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
        <Card title="모델별 사용량" icon={Bot}>
          <DataTable caption="모델별 사용량" head={["모델", "호출", "입력 토큰", "출력 토큰", "추정 비용"]}>
            {metrics.llmByModel.map((m) => (
              <tr key={m.model}>
                <th scope="row">{m.model}</th>
                <td>{m.calls}</td>
                <td>{m.inputTokens.toLocaleString("ko-KR")}</td>
                <td>{m.outputTokens.toLocaleString("ko-KR")}</td>
                <td>{m.priced ? usd(m.estimatedCostUsd) : "단가 없음"}</td>
              </tr>
            ))}
          </DataTable>
          <p className="text-xs leading-relaxed text-muted">
            {ADMIN_MESSAGES.costNote} 단가 출처:{" "}
            <a href={metrics.pricingSource} className="font-medium text-primary-700 hover:underline dark:text-primary-300" rel="noreferrer" target="_blank">
              Anthropic 가격 문서
            </a>
            {metrics.pricingCheckedOn ? ` (${metrics.pricingCheckedOn} 확인)` : ""}
          </p>
        </Card>

        <Card title="채점 프롬프트 버전별 평균 점수" icon={Activity}>
          <DataTable caption="채점 프롬프트 버전별 평균 점수" head={["버전", "평가 수", "평균 총점"]}>
            {metrics.promptVersionScores.map((p) => (
              <tr key={p.promptVersion}>
                <th scope="row">{p.promptVersion === "none" ? "LLM 미사용(모두 건너뜀)" : p.promptVersion}</th>
                <td>{p.evaluations}</td>
                <td>{Number(p.averageTotalScore).toFixed(2)}</td>
              </tr>
            ))}
          </DataTable>
        </Card>

        <Card title="인젝션 탐지 (출처별)" icon={AlertTriangle}>
          {metrics.injectionBySource.length === 0 ? (
            <p className="text-sm text-muted">{ADMIN_MESSAGES.noInjections}</p>
          ) : (
            <DataTable caption="인젝션 탐지 (출처별)" head={["출처", "건수"]}>
              {metrics.injectionBySource.map((s) => (
                <tr key={s.source}>
                  <th scope="row">{s.source}</th>
                  <td>{s.count}건</td>
                </tr>
              ))}
            </DataTable>
          )}
        </Card>

        <Card title="파기 작업" icon={Trash2}>
          <DataTable caption="파기 작업" head={["시작", "방식", "대상", "파기"]}>
            {metrics.purgeRuns.map((r) => (
              <tr key={r.startedAt}>
                <th scope="row">{new Date(r.startedAt).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" })}</th>
                <td>{r.trigger === "MANUAL" ? "수동" : "예약"}</td>
                <td>{r.targetCount}</td>
                <td>{r.deletedCount}</td>
              </tr>
            ))}
          </DataTable>
          {metrics.purgeRuns.length === 0 && <p className="text-sm text-muted">{ADMIN_MESSAGES.noRuns}</p>}
        </Card>
      </div>
    </>
  );
}

function Card({ title, icon: Icon, children }: { title: string; icon?: React.ComponentType<{ className?: string }>; children: React.ReactNode }) {
  return (
    // min-w-0: 안의 가로 스크롤 표가 카드와 페이지를 넓히지 않게 한다(좁은 화면)
    <section className="card flex min-w-0 flex-col gap-4 p-6">
      <h2 className="flex items-center gap-2 text-base font-bold">
        {Icon && <Icon aria-hidden="true" className="size-4 text-muted" />}
        {title}
      </h2>
      {children}
    </section>
  );
}

/** 표 제목(caption)은 화면 읽기용으로 두고, 눈에는 카드 제목이 보인다 */
function DataTable({ caption, head, children }: { caption: string; head: string[]; children: React.ReactNode }) {
  return (
    <div className="overflow-x-auto rounded-xl ring-1 ring-line">
      <table className="data-table w-full text-left text-sm tabular-nums">
        <caption className="sr-only">{caption}</caption>
        <thead>
          <tr>
            {head.map((h) => (
              <th key={h} scope="col">
                {h}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>{children}</tbody>
      </table>
    </div>
  );
}

function Stat({
  icon: Icon,
  label,
  value,
  note,
  warn = false,
}: {
  icon: React.ComponentType<{ className?: string }>;
  label: string;
  value: string | number;
  note?: string;
  warn?: boolean;
}) {
  return (
    <div className="card flex flex-col gap-3 p-5">
      <p className="flex items-center justify-between gap-2 text-sm font-medium text-muted">
        {label}
        <span
          aria-hidden="true"
          className={cx(
            "grid size-8 place-items-center rounded-lg",
            warn ? "bg-red-50 text-red-600 dark:bg-red-950 dark:text-red-300" : "bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300",
          )}
        >
          <Icon className="size-4" />
        </span>
      </p>
      <p className={cx("text-2xl font-extrabold tabular-nums", warn && "text-red-600 dark:text-red-400")} aria-label={label}>
        {value}
      </p>
      {note && <p className="text-xs text-muted">{note}</p>}
    </div>
  );
}
