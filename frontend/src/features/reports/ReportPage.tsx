"use client";

import { Page, PageHeader } from "@/features/layout/Page";
import { ChevronDown, CircleAlert, Lightbulb, MessageSquareQuote, ThumbsUp } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { useId, useLayoutEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import type { ShownText } from "@/lib/chunked-text";
import { toUserMessage } from "@/lib/errors";
import { type AnswerMetrics, type MetricsSummary, type QuestionFeedback, type Report, retryReport } from "./api";
import { ShareLinks } from "./ShareLinks";
import { useFeedbackStream } from "./useFeedbackStream";
import { useReport } from "./useReport";
import { badgeClass, buttonClass, cx } from "@/lib/ui";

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

  if (state.kind === "loading") return <p className="p-8 text-muted">리포트를 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    const message =
      state.code === "NOT_FOUND" ? REPORT_MESSAGES.notFound : state.code === "INVALID_STATE" ? REPORT_MESSAGES.notReady : state.message;
    return (
      <Page className="gap-4">
        <p role="alert" className="text-red-600">
          {message}
        </p>
        <Link href={`/interviews/${id}`} className="text-sm underline">
          면접으로 돌아가기
        </Link>
      </Page>
    );
  }

  const report = state.report;
  return (
    <Page>
      <PageHeader title="면접 리포트" back={{ href: "/dashboard", label: "대시보드" }} />

      <section role="status" aria-live="polite" aria-label="평가 상태">
        {report.status === "PREPARING" && (
          <p className="rounded-xl bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{REPORT_MESSAGES.preparing}</p>
        )}
        {report.status === "PENDING" && (
          <p className="rounded-xl bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{REPORT_MESSAGES.pending}</p>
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
          <ReportBody report={report} feedbackOf={feedback.display} />
          {/* 결과를 먼저 보여 주고 공유는 그 아래에 둔다 */}
          <ShareLinks interviewId={id} />
        </>
      )}
    </Page>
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
    <div className="flex flex-col gap-2 rounded-xl bg-red-50 p-4 text-red-800 dark:bg-red-950 dark:text-red-200">
      <p>{REPORT_MESSAGES.failed}</p>
      {report.retriesLeft > 0 ? (
        <button
          type="button"
          onClick={onRetry}
          disabled={pending}
          className={buttonClass("danger", "sm", "self-start")}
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
export function ReportBody({ report, feedbackOf = fullFeedback }: { report: ReportBodyData; feedbackOf?: (seq: number, full: string) => ShownText }) {
  return (
    <>
      {/* 넓은 화면: 총점, 역량별 점수, 강점과 약점을 한 줄에. 좁아지면 강점과 약점이 아래 줄로 내려간다 */}
      <div className="grid gap-4 md:grid-cols-[minmax(0,16rem)_minmax(0,1fr)] 2xl:grid-cols-[minmax(0,16rem)_minmax(0,1.3fr)_minmax(0,1fr)]">
        <section aria-label="총점" className="card flex flex-col items-center justify-center gap-4 p-8 text-center">
          <p className="grid size-24 place-items-center rounded-full bg-primary text-5xl font-extrabold text-white shadow-lg shadow-primary/25" aria-label="등급">
            {report.grade}
          </p>
          <p className="text-muted">
            총점 <span className="text-3xl font-extrabold text-zinc-900 tabular-nums dark:text-zinc-100">{Number(report.totalScore ?? 0).toFixed(2)}</span> / 100
          </p>
        </section>

        <section aria-labelledby="competency-title" className="card flex flex-col gap-4 p-6 sm:p-8">
          <h2 id="competency-title" className="text-lg font-bold">
            역량별 점수
          </h2>
          <ul aria-label="역량별 점수" className="flex flex-col gap-4">
            {report.competencyScores.map((c) => (
              <li key={c.competencyName} className="flex flex-col gap-2">
                <span className="flex items-baseline justify-between gap-3">
                  <span className="font-semibold">
                    {c.competencyName} <span className="ml-1 text-sm font-normal text-muted">가중치 {c.weight}</span>
                  </span>
                  <span className="font-bold text-primary-700 tabular-nums">{Number(c.score).toFixed(2)} / 5</span>
                </span>
                {/* 5점 만점에서 얼마나 찼는지. 숫자가 옆에 있으므로 화면 읽기에서는 숨긴다 */}
                <span aria-hidden="true" className="h-2.5 rounded-full bg-zinc-100 dark:bg-zinc-800">
                  <span className="block h-full rounded-full bg-primary" style={{ width: `${Math.max(0, Math.min(100, (Number(c.score) / 5) * 100))}%` }} />
                </span>
              </li>
            ))}
          </ul>
        </section>

        <div className="grid gap-4 sm:grid-cols-2 md:col-span-2 2xl:col-span-1 2xl:grid-cols-1">
          <Highlights title="강점" items={report.strengths} tone="good" />
          <Highlights title="약점" items={report.weaknesses} tone="caution" />
        </div>
      </div>

      <div className={cx("grid items-start gap-6", report.answerMetrics && "xl:grid-cols-[minmax(0,1fr)_22rem] 2xl:grid-cols-[minmax(0,1fr)_26rem]")}>
        <section aria-labelledby="questions-title" className="flex min-w-0 flex-col gap-4">
          <h2 id="questions-title" className="mt-4 text-xl font-bold">
            질문별 피드백
          </h2>
          <ol aria-label="질문별 피드백" className="flex flex-col gap-4">
            {report.questions.map((q) => (
              <QuestionItem key={q.seq} q={q} feedback={feedbackOf(q.seq, q.feedback)} />
            ))}
          </ol>
        </section>

        {report.answerMetrics && (
          <div className="xl:sticky xl:top-20 xl:mt-14">
            <SummarySection summary={report.answerMetrics} />
          </div>
        )}
      </div>
    </>
  );
}

function Highlights({ title, items, tone }: { title: string; items: string[]; tone: "good" | "caution" }) {
  const Icon = tone === "good" ? ThumbsUp : CircleAlert;
  return (
    <section aria-label={title} className="card flex flex-col gap-3 p-6">
      <h2 className="flex items-center gap-2 font-bold">
        <span aria-hidden="true" className={`grid size-8 place-items-center rounded-lg ${tone === "good" ? "bg-good-soft text-good" : "bg-caution-soft text-caution"}`}>
          <Icon className="size-4" />
        </span>
        {title}
      </h2>
      {items.length === 0 ? (
        <p className="text-sm text-muted">없음</p>
      ) : (
        <ul className="flex flex-col gap-2 text-[0.95rem] leading-relaxed">
          {items.map((t) => (
            <li key={t} className="flex gap-2">
              <span aria-hidden="true" className={`mt-2.5 size-1.5 shrink-0 rounded-full ${tone === "good" ? "bg-good" : "bg-caution"}`} />
              <span>{t}</span>
            </li>
          ))}
        </ul>
      )}
    </section>
  );
}

/** [feedback]은 화면에 보일 피드백이다. 조각을 받는 중이면 앞부분이다 (REQ-RT-01) */
function QuestionItem({ q, feedback }: { q: QuestionFeedback; feedback: ShownText }) {
  // 좁은 화면에서는 질문, 점수, 피드백만 먼저 보이고 답변과 근거는 펼쳐서 본다. 넓은 화면은 항상 펼친다
  const [open, setOpen] = useState(false);
  const detailId = useId();
  return (
    <li className="card grid gap-4 p-6 sm:p-8 xl:grid-cols-2 xl:gap-8">
      <div className="flex min-w-0 flex-col gap-4">
        <p className="flex items-center justify-between gap-2 text-sm font-semibold text-muted">
          <span>
            질문 {q.seq}, {q.competencyName}
          </span>
          <span className={badgeClass("primary", "rounded-full px-3 text-sm tabular-nums")}>{q.score} / 5</span>
        </p>
        <p className="text-lg leading-snug font-bold">{q.question}</p>
        {(q.feedback || q.improvedAnswer) && (
          <dl className="grid gap-3 text-sm leading-relaxed">
            {q.feedback && (
              <div className="flex flex-col gap-1.5 rounded-xl bg-primary-soft p-4 dark:bg-primary-950">
                <dt className="flex items-center gap-1.5 font-bold text-primary-700 dark:text-primary-300">
                  <MessageSquareQuote aria-hidden="true" className="size-4" />
                  피드백
                </dt>
                <dd aria-label="피드백" aria-busy={feedback.streaming}>
                  {feedback.text}
                </dd>
              </div>
            )}
            {q.improvedAnswer && (
              <div className="flex flex-col gap-1.5 rounded-xl bg-good-soft p-4 dark:bg-zinc-800">
                <dt className="flex items-center gap-1.5 font-bold text-good dark:text-emerald-300">
                  <Lightbulb aria-hidden="true" className="size-4" />
                  개선 답안 예시
                </dt>
                <dd>{q.improvedAnswer}</dd>
              </div>
            )}
          </dl>
        )}
      </div>
      <div className="flex min-w-0 flex-col gap-4">
        <button
          type="button"
          aria-expanded={open}
          aria-controls={detailId}
          onClick={() => setOpen((v) => !v)}
          className="flex w-fit items-center gap-1 text-sm font-semibold text-primary-700 sm:hidden dark:text-primary-300"
        >
          {open ? "내 답변 접기" : "내 답변과 근거 보기"}
          <ChevronDown aria-hidden="true" className={cx("size-4 transition-transform", open && "rotate-180")} />
        </button>
        <div id={detailId} className={cx("flex-col gap-4 border-t border-line pt-4 sm:flex xl:border-t-0 xl:border-l xl:pt-0 xl:pl-8", open ? "flex" : "hidden")}>
          <p className="text-xs font-bold text-muted">내 답변</p>
          {q.skipped ? (
            <p className="text-sm text-muted">건너뛴 질문</p>
          ) : (
            <p className="rounded-2xl rounded-tl-md bg-zinc-100 px-4 py-3 text-sm leading-relaxed whitespace-pre-wrap text-zinc-700 dark:bg-zinc-800 dark:text-zinc-300">{q.answer}</p>
          )}
          {q.followUps.length > 0 && (
            <ul aria-label={`질문 ${q.seq}의 꼬리 질문`} className="flex flex-col gap-3 border-l-2 border-primary-soft pl-4 text-sm dark:border-primary-950">
              {q.followUps.map((f, i) => (
                <li key={i} className="flex flex-col gap-1.5">
                  <p className="flex items-start gap-1.5 font-semibold">
                    <span aria-hidden="true" className="mt-0.5 rounded bg-primary-soft px-1.5 text-xs leading-5 font-bold text-primary-700 dark:bg-primary-950 dark:text-primary-300">
                      꼬리
                    </span>
                    {f.question}
                  </p>
                <p className="leading-relaxed text-muted">{f.skipped ? "건너뜀" : f.answer}</p>
              </li>
            ))}
          </ul>
        )}
        {q.metrics && <MetricsLine metrics={q.metrics} label={`질문 ${q.seq} 답변 지표`} />}
        <dl className="text-sm leading-relaxed">
          <dt className="text-xs font-bold text-muted">근거</dt>
          <dd className="mt-1">{q.rationale}</dd>
        </dl>
        </div>
      </div>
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
    <section aria-label="답변 분석 지표" className="card flex flex-col gap-4 p-6 text-sm sm:p-8">
      <h2 className="text-lg font-bold">답변 분석</h2>
      {summary.answerCount === 0 ? (
        <p className="text-muted">{REPORT_MESSAGES.metricsEmpty}</p>
      ) : (
        <dl className="grid grid-cols-[auto_1fr] gap-x-6 gap-y-3 [&>dt]:font-semibold [&>dt]:text-zinc-500">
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
    <div aria-label={label} className="flex flex-col gap-1 text-xs leading-relaxed text-muted">
      <p>
        공백 제외 {metrics.charCount}자 ({LENGTH_LABEL[metrics.lengthStatus]}), 문장 {metrics.sentenceCount}개, 습관어{" "}
        {fillerText(metrics.fillerCounts)}, 수치 근거 {metrics.quantitativeCount}회
      </p>
      {metrics.starGuides.length > 0 && (
        <ul aria-label={`${label} STAR 안내`} className="list-disc pl-5 text-muted">
          {metrics.starGuides.map((g) => (
            <li key={g}>{g}</li>
          ))}
        </ul>
      )}
    </div>
  );
}
