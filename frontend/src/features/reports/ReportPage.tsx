"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { useLayoutEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import type { ShownText } from "@/lib/chunked-text";
import { toUserMessage } from "@/lib/errors";
import { type AnswerMetrics, type MetricsSummary, type QuestionFeedback, type Report, retryReport } from "./api";
import { ShareLinks } from "./ShareLinks";
import { useFeedbackStream } from "./useFeedbackStream";
import { useReport } from "./useReport";

export const REPORT_MESSAGES = {
  notFound: "리포트를 찾을 수 없습니다.",
  notReady: "면접이 끝나야 리포트를 볼 수 있습니다.",
  preparing: "평가를 준비하고 있습니다. 잠시만 기다려 주세요.",
  pending: "답변을 채점하고 있습니다. 잠시만 기다려 주세요.",
  failed: "평가를 마치지 못했습니다. 다시 평가를 요청할 수 있으며 이용권은 차감되지 않습니다.",
  noRetries: "재평가 횟수를 모두 사용했습니다.",
  metricsEmpty: "분석할 답변이 없습니다. 모든 질문을 건너뛰었습니다.",
} as const;

/** /interviews/[id]/report 경로에서 id를 읽는다 */
export function ReportRoute() {
  const params = useParams<{ id: string }>();
  const id = Number(params.id);
  if (!Number.isInteger(id) || id <= 0) {
    return (
      <p role="alert" className="p-8 text-red-600">
        {REPORT_MESSAGES.notFound}
      </p>
    );
  }
  return <ReportPage id={id} />;
}

/** 리포트 (REQ-EVAL-04, 05): 평가 중, 실패와 재평가, 완료(총점, 등급, 역량별 점수, 강점과 약점, 질문별 피드백) */
export function ReportPage({ id }: { id: number }) {
  return <RequireAuth>{() => <ReportContent id={id} />}</RequireAuth>;
}

function ReportContent({ id }: { id: number }) {
  const { state, reload } = useReport(id);
  // 채점 중인 리포트를 본 화면만 피드백 스트림을 연다. 평가가 끝난 뒤에도 남은 조각을 받도록 화면을 떠날 때까지 연결해 둔다 (REQ-RT-01)
  const status = state.kind === "ok" ? state.report.status : null;
  const [watching, setWatching] = useState(false);
  if (!watching && (status === "PENDING" || status === "PREPARING")) setWatching(true);
  // 평가 결과를 처음 조회했을 때 아직 받은 조각이 없으면 피드백이 이미 다 보인 것이다. 늦게 온 조각으로 글자가 줄어들지 않게 한다
  const [allShown, setAllShown] = useState<boolean | null>(null);
  const feedback = useFeedbackStream(id, watching, allShown === true);
  if (allShown === null && status === "EVALUATED") setAllShown(!feedback.received);

  if (state.kind === "loading") return <p className="p-8 text-zinc-500">리포트를 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    const message =
      state.code === "NOT_FOUND" ? REPORT_MESSAGES.notFound : state.code === "INVALID_STATE" ? REPORT_MESSAGES.notReady : state.message;
    return (
      <main className="mx-auto flex w-full max-w-3xl flex-col gap-4 px-4 py-12">
        <p role="alert" className="text-red-600">
          {message}
        </p>
        <Link href={`/interviews/${id}`} className="text-sm underline">
          면접으로 돌아가기
        </Link>
      </main>
    );
  }

  const report = state.report;
  return (
    <main className="mx-auto flex w-full max-w-6xl flex-1 flex-col gap-8 px-5 py-12 sm:px-8">
      <header className="flex flex-col gap-2">
        <Link href="/dashboard" className="text-sm text-zinc-500 underline underline-offset-4">
          대시보드
        </Link>
        <h1 className="font-serif text-3xl font-bold tracking-tight">면접 리포트</h1>
      </header>

      <section role="status" aria-live="polite" aria-label="평가 상태">
        {report.status === "PREPARING" && (
          <p className="rounded-lg bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{REPORT_MESSAGES.preparing}</p>
        )}
        {report.status === "PENDING" && (
          <p className="rounded-lg bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{REPORT_MESSAGES.pending}</p>
        )}
        {report.status === "EVAL_FAILED" && <Failed id={id} report={report} onRetried={reload} />}
        {report.status !== "EVALUATED" && feedback.streaming && (
          <p aria-label="받고 있는 피드백" className="text-sm">
            질문 {feedback.streaming.key} 피드백: {feedback.streaming.text}
          </p>
        )}
      </section>

      {report.status === "EVALUATED" && (
        <>
          {/* 결과를 먼저 보여 주고 공유는 그 아래에 둔다 */}
          <ReportBody report={report} feedbackOf={feedback.display}>
            <ShareLinks interviewId={id} />
          </ReportBody>
        </>
      )}
    </main>
  );
}

function Failed({ id, report, onRetried }: { id: number; report: Report; onRetried: () => void }) {
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  // 떠났다 돌아오면(Activity) 요청 중 상태가 남지 않게 한다 (개발 기록 사례 16)
  useLayoutEffect(() => () => setPending(false), []);

  async function onRetry() {
    setPending(true);
    setError(null);
    try {
      await retryReport(id);
      onRetried();
    } catch (e) {
      setError(toUserMessage(e));
    } finally {
      setPending(false);
    }
  }

  return (
    <div className="flex flex-col gap-2 rounded-lg bg-red-50 p-4 text-red-800 dark:bg-red-950 dark:text-red-200">
      <p>{REPORT_MESSAGES.failed}</p>
      {report.retriesLeft > 0 ? (
        <button
          type="button"
          onClick={onRetry}
          disabled={pending}
          className="self-start rounded-lg bg-red-700 px-3 py-1.5 text-sm font-semibold text-white disabled:opacity-60"
        >
          다시 평가 (남은 횟수 {report.retriesLeft}회)
        </button>
      ) : (
        <p>{REPORT_MESSAGES.noRetries}</p>
      )}
      {error && (
        <p role="alert" className="text-sm">
          {error}
        </p>
      )}
    </div>
  );
}

/** 리포트 본문에 필요한 값. 작성자 리포트와 공유 리포트(#18)가 같은 모양이다 */
export type ReportBodyData = Pick<Report, "grade" | "totalScore" | "competencyScores" | "strengths" | "weaknesses" | "questions" | "answerMetrics">;

/** 조회한 피드백을 그대로 보인다 (공유 화면처럼 스트림이 없을 때) */
const fullFeedback = (_seq: number, full: string): ShownText => ({ text: full, streaming: false });

/**
 * 총점, 등급, 역량별 점수, 강점과 약점, 질문별 피드백, 답변 분석 (공유 화면도 쓴다).
 * [feedbackOf]는 질문별로 지금 보일 피드백을 준다. 작성자 화면은 실시간 표시(REQ-RT-01)에 쓴다
 */
export function ReportBody({
  report,
  feedbackOf = fullFeedback,
  children,
}: {
  report: ReportBodyData;
  feedbackOf?: (seq: number, full: string) => ShownText;
  /** 질문별 피드백과 답변 분석 아래에 이어 붙일 내용 (작성자 화면의 공유 링크) */
  children?: React.ReactNode;
}) {
  return (
    <div className="grid gap-10 lg:grid-cols-[minmax(0,23rem)_minmax(0,1fr)] lg:items-start lg:gap-14">
      {/* 면접관 자리: 평가 요약. 넓은 화면에서는 질문별 피드백을 읽는 동안 옆에 붙어 있다 */}
      <aside className="seat flex flex-col gap-8 rounded-xl p-6 sm:p-8 lg:sticky lg:top-6">
        <section aria-label="총점" className="flex items-end gap-5">
          <p className="font-serif text-8xl leading-none font-bold text-seat-ink" aria-label="등급">
            {report.grade}
          </p>
          <p className="pb-2 text-seat-muted">
            총점 <span className="text-2xl font-semibold text-seat-ink tabular-nums">{Number(report.totalScore ?? 0).toFixed(2)}</span> / 100
          </p>
        </section>

        <section aria-labelledby="competency-title" className="flex flex-col gap-3">
          <h2 id="competency-title" className="text-sm font-semibold text-seat-muted">
            역량별 점수
          </h2>
          <ul aria-label="역량별 점수" className="flex flex-col gap-4">
            {report.competencyScores.map((c) => (
              <li key={c.competencyName} className="flex flex-col gap-1.5">
                <span className="flex items-baseline justify-between gap-3">
                  <span>
                    {c.competencyName} <span className="text-sm text-seat-muted">가중치 {c.weight}</span>
                  </span>
                  <span className="font-semibold tabular-nums">{Number(c.score).toFixed(2)} / 5</span>
                </span>
                {/* 5점 만점에서 얼마나 찼는지. 숫자가 옆에 있으므로 화면 읽기에서는 숨긴다 */}
                <span aria-hidden="true" className="h-1 rounded-full bg-seat-line">
                  <span className="block h-full rounded-full bg-seat-ink" style={{ width: `${Math.max(0, Math.min(100, (Number(c.score) / 5) * 100))}%` }} />
                </span>
              </li>
            ))}
          </ul>
        </section>

        <Highlights title="강점" items={report.strengths} />
        <Highlights title="약점" items={report.weaknesses} />
      </aside>

      <div className="flex flex-col gap-12">
        <section aria-labelledby="questions-title" className="flex flex-col gap-3">
          <h2 id="questions-title" className="font-serif text-2xl font-bold">
            질문별 피드백
          </h2>
          <ol aria-label="질문별 피드백" className="flex flex-col divide-y divide-zinc-200 border-t border-zinc-200 dark:divide-zinc-800 dark:border-zinc-800">
            {report.questions.map((q) => (
              <QuestionItem key={q.seq} q={q} feedback={feedbackOf(q.seq, q.feedback)} />
            ))}
          </ol>
        </section>

        {report.answerMetrics && <SummarySection summary={report.answerMetrics} />}
        {children}
      </div>
    </div>
  );
}

function Highlights({ title, items }: { title: string; items: string[] }) {
  return (
    <section aria-label={title} className="flex flex-col gap-2 border-t border-seat-line pt-5">
      <h2 className="text-sm font-semibold text-seat-muted">{title}</h2>
      {items.length === 0 ? (
        <p className="text-sm text-seat-muted">없음</p>
      ) : (
        <ul className="interviewer flex list-disc flex-col gap-2 pl-5 text-[0.95rem]">
          {items.map((t) => (
            <li key={t}>{t}</li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** [feedback]은 화면에 보일 피드백이다. 조각을 받는 중이면 앞부분이다 (REQ-RT-01) */
function QuestionItem({ q, feedback }: { q: QuestionFeedback; feedback: ShownText }) {
  return (
    <li className="flex flex-col gap-3 py-6">
      <p className="flex items-center justify-between gap-2 text-sm text-zinc-500">
        <span>
          질문 {q.seq}, {q.competencyName}
        </span>
        <span className="font-semibold text-zinc-900 dark:text-zinc-100">{q.score} / 5</span>
      </p>
      <p className="interviewer text-lg">{q.question}</p>
      {q.skipped ? (
        <p className="text-sm text-zinc-500">건너뛴 질문</p>
      ) : (
        <p className="whitespace-pre-wrap text-sm text-zinc-700 dark:text-zinc-300">{q.answer}</p>
      )}
      {q.followUps.length > 0 && (
        <ul aria-label={`질문 ${q.seq}의 꼬리 질문`} className="flex flex-col gap-3 border-l-2 border-zinc-200 pl-4 text-sm dark:border-zinc-700">
          {q.followUps.map((f, i) => (
            <li key={i}>
              <p className="interviewer text-base">{f.question}</p>
              <p className="text-zinc-600 dark:text-zinc-400">{f.skipped ? "건너뜀" : f.answer}</p>
            </li>
          ))}
        </ul>
      )}
      {q.metrics && <MetricsLine metrics={q.metrics} label={`질문 ${q.seq} 답변 지표`} />}
      <dl className="flex flex-col gap-1 text-sm">
        <dt className="font-semibold">근거</dt>
        <dd>{q.rationale}</dd>
        {q.feedback && (
          <>
            <dt className="font-semibold">피드백</dt>
            <dd aria-label="피드백" aria-busy={feedback.streaming} className="interviewer text-base">
              {feedback.text}
            </dd>
          </>
        )}
        {q.improvedAnswer && (
          <>
            <dt className="font-semibold">개선 답안 예시</dt>
            <dd>{q.improvedAnswer}</dd>
          </>
        )}
      </dl>
    </li>
  );
}

export const LENGTH_LABEL: Record<AnswerMetrics["lengthStatus"], string> = { SHORT: "짧음", OK: "적정", LONG: "김" };

function fillerText(counts: Record<string, number>) {
  const entries = Object.entries(counts);
  return entries.length === 0 ? "없음" : entries.map(([word, n]) => `${word} ${n}회`).join(", ");
}

/** 답변 분석 요약 (REQ-ANA-01~04). LLM 없이 계산한 값이다 */
function SummarySection({ summary }: { summary: MetricsSummary }) {
  const missing = Object.entries(summary.starMissingCounts).filter(([, n]) => n > 0);
  return (
    <section aria-label="답변 분석 지표" className="flex flex-col gap-2 border-t border-zinc-300 pt-5 dark:border-zinc-700 text-sm">
      <h2 className="text-lg font-semibold">답변 분석</h2>
      {summary.answerCount === 0 ? (
        <p className="text-zinc-500">{REPORT_MESSAGES.metricsEmpty}</p>
      ) : (
        <dl className="grid grid-cols-[auto_1fr] gap-x-4 gap-y-1">
          <dt>분석한 답변</dt>
          <dd>{summary.answerCount}개</dd>
          <dt>평균 길이</dt>
          <dd>
            공백 제외 {Number(summary.averageCharCount).toFixed(1)}자 (권장 {summary.recommendedMinLength.toLocaleString("ko-KR")}–
            {summary.recommendedMaxLength.toLocaleString("ko-KR")}자, 짧음 {summary.shortCount}개, 김 {summary.longCount}개)
          </dd>
          <dt>습관어</dt>
          <dd>{fillerText(summary.fillerCounts)}</dd>
          <dt>수치 근거</dt>
          <dd>{summary.quantitativeCount}회</dd>
          <dt>STAR</dt>
          <dd>{missing.length === 0 ? "모든 답변에 네 요소가 있습니다" : missing.map(([el, n]) => `${el} 빠짐 ${n}개`).join(", ")}</dd>
        </dl>
      )}
    </section>
  );
}

/** 답변 하나의 지표와 빠진 STAR 요소 안내 */
function MetricsLine({ metrics, label }: { metrics: AnswerMetrics; label: string }) {
  return (
    <div aria-label={label} className="flex flex-col gap-1 rounded-lg bg-zinc-50 p-3 text-sm dark:bg-zinc-900">
      <p>
        공백 제외 {metrics.charCount}자 ({LENGTH_LABEL[metrics.lengthStatus]}), 문장 {metrics.sentenceCount}개, 습관어{" "}
        {fillerText(metrics.fillerCounts)}, 수치 근거 {metrics.quantitativeCount}회
      </p>
      {metrics.starGuides.length > 0 && (
        <ul aria-label={`${label} STAR 안내`} className="list-disc pl-5 text-zinc-600 dark:text-zinc-400">
          {metrics.starGuides.map((g) => (
            <li key={g}>{g}</li>
          ))}
        </ul>
      )}
    </div>
  );
}
