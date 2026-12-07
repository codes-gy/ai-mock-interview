"use client";

import { ChevronRight, Play, Plus } from "lucide-react";
import Link from "next/link";
import { useEffect, useMemo, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { getGrowth, type Growth } from "@/features/growth/GrowthPanel";
import { type InterviewSummary, listInterviews } from "@/features/interviews/api";
import { STATUS_LABEL } from "@/features/interviews/RecentInterviews";
import { type JobPostingSummary, listJobPostings } from "@/features/job-postings/api";
import { Page, PageHeader } from "@/features/layout/Page";
import { toUserMessage } from "@/lib/errors";
import { badgeClass, buttonClass, cx } from "@/lib/ui";

export const RESULTS_MESSAGES = {
  empty: "아직 본 면접이 없습니다. 공고를 고르고 첫 면접을 시작해 보세요.",
  deletedPosting: "목록에서 지운 공고",
  noRecord: "기록 없음",
} as const;

type Session = Growth["sessions"][number];
type Row = { interview: InterviewSummary; posting?: JobPostingSummary; session?: Session };
type Filter = "all" | "evaluated" | "inProgress" | "other";

const FILTERS: Array<{ key: Filter; label: string; match: (s: InterviewSummary["status"]) => boolean }> = [
  { key: "all", label: "전체", match: () => true },
  { key: "evaluated", label: "평가 완료", match: (s) => s === "EVALUATED" },
  { key: "inProgress", label: "진행 중", match: (s) => s === "READY" || s === "IN_PROGRESS" || s === "COMPLETED" },
  { key: "other", label: "실패, 포기", match: (s) => s === "EVAL_FAILED" || s === "ABANDONED" || s === "EXPIRED" || s === "FAILED" },
];

/** 상태마다 갈 곳: 리포트가 있으면 리포트, 진행 중이면 면접, 그 밖에는 면접 기록 */
function destination(i: InterviewSummary): { href: string; label: string } {
  if (i.status === "EVALUATED" || i.status === "COMPLETED" || i.status === "EVAL_FAILED") return { href: `/interviews/${i.id}/report`, label: "리포트 보기" };
  if (i.status === "IN_PROGRESS" || i.status === "READY") return { href: `/interviews/${i.id}`, label: "이어서 답하기" };
  return { href: `/interviews/${i.id}`, label: "기록 보기" };
}

const STATUS_TONE: Record<InterviewSummary["status"], "info" | "good" | "danger" | "neutral"> = {
  READY: "info",
  IN_PROGRESS: "info",
  COMPLETED: "info",
  EVALUATED: "good",
  EVAL_FAILED: "danger",
  ABANDONED: "neutral",
  EXPIRED: "neutral",
  FAILED: "danger",
};

const GRADE_ORDER = ["S", "A", "B", "C", "D"] as const;

const dateFormat = new Intl.DateTimeFormat("ko-KR", { timeZone: "Asia/Seoul", year: "numeric", month: "short", day: "numeric", hour: "2-digit", minute: "2-digit" });

/**
 * 면접 결과 모아 보기 (/results, REQ-GRW-03). 지난 면접 전체를 최신순으로 공고, 상태, 등급과 총점과 함께 보여 주고
 * 리포트나 진행 중인 면접으로 보낸다. 맨 위에는 실제 기록으로 센 요약(본 면접, 평가 완료, 평균 총점, 최고 등급)을 둔다.
 */
export function ResultsPage() {
  return <RequireAuth>{() => <ResultsContent />}</RequireAuth>;
}

function ResultsContent() {
  const [rows, setRows] = useState<Row[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [filter, setFilter] = useState<Filter>("all");

  useEffect(() => {
    let active = true;
    Promise.all([listInterviews(), getGrowth(), listJobPostings().catch(() => [] as JobPostingSummary[])])
      .then(([interviews, growth, postings]) => {
        if (!active) return;
        const postingById = new Map(postings.map((p) => [p.id, p]));
        const sessionById = new Map(growth.sessions.map((s) => [s.interviewId, s]));
        const sorted = [...interviews].sort((a, b) => Date.parse(b.startedAt) - Date.parse(a.startedAt) || b.id - a.id);
        setRows(sorted.map((interview) => ({ interview, posting: postingById.get(interview.jobPostingId), session: sessionById.get(interview.id) })));
      })
      .catch((e: unknown) => active && setError(toUserMessage(e)));
    return () => {
      active = false;
    };
  }, []);

  const counts = useMemo(() => Object.fromEntries(FILTERS.map((f) => [f.key, rows?.filter((r) => f.match(r.interview.status)).length ?? 0])) as Record<Filter, number>, [rows]);
  const shown = rows?.filter((r) => FILTERS.find((f) => f.key === filter)!.match(r.interview.status)) ?? [];

  return (
    <Page>
      <PageHeader
        title="면접 결과"
        back={{ href: "/dashboard", label: "대시보드" }}
        description="지난 면접을 모두 모아 봅니다. 평가가 끝난 면접은 리포트에서 역량별 점수와 질문별 피드백을 볼 수 있습니다."
        actions={
          <Link href="/interviews/new" className={buttonClass("primary", "md")}>
            <Plus aria-hidden="true" className="size-4" />
            면접 시작
          </Link>
        }
      />

      {error && (
        <p role="alert" className="text-danger">
          {error}
        </p>
      )}
      {!rows && !error && <p className="text-muted">면접 결과를 불러오고 있습니다…</p>}

      {rows && (
        <>
          <Summary rows={rows} />

          <div role="group" aria-label="결과 거르기" className="flex flex-wrap gap-2">
            {FILTERS.map((f) => (
              <button
                key={f.key}
                type="button"
                aria-pressed={filter === f.key}
                onClick={() => setFilter(f.key)}
                className={cx(
                  "rounded-full px-3.5 py-1.5 text-sm font-semibold ring-1 ring-line transition-colors",
                  filter === f.key ? "bg-primary text-white ring-transparent" : "bg-surface text-muted hover:text-zinc-900 dark:hover:text-zinc-100",
                )}
              >
                {f.label} <span className="tabular-nums">{counts[f.key]}</span>
              </button>
            ))}
          </div>

          {rows.length === 0 ? (
            <section className="card flex flex-col items-center gap-3 px-6 py-16 text-center">
              <span aria-hidden="true" className="grid size-14 place-items-center rounded-2xl bg-primary-soft text-primary-700">
                <Play className="size-7" />
              </span>
              <p className="max-w-sm text-sm text-muted">{RESULTS_MESSAGES.empty}</p>
              <Link href="/interviews/new" className={buttonClass("secondary", "md")}>
                면접 시작
              </Link>
            </section>
          ) : (
            <ul aria-label="면접 결과 목록" className="card divide-y divide-line overflow-hidden">
              {shown.map((row) => (
                <ResultRow key={row.interview.id} row={row} />
              ))}
            </ul>
          )}
        </>
      )}
    </Page>
  );
}

/** 결과 요약: 실제 기록으로만 센다(지어낸 수치 없음). 평가가 끝난 면접이 없으면 "기록 없음" */
function Summary({ rows }: { rows: Row[] }) {
  const sessions = rows.flatMap((r) => (r.session ? [r.session] : []));
  const average = sessions.length > 0 ? sessions.reduce((sum, s) => sum + Number(s.totalScore), 0) / sessions.length : null;
  const best = GRADE_ORDER.find((g) => sessions.some((s) => s.grade === g)) ?? null;
  const stats = [
    { label: "본 면접", value: rows.length > 0 ? `${rows.length}회` : RESULTS_MESSAGES.noRecord },
    { label: "평가 완료", value: sessions.length > 0 ? `${sessions.length}회` : RESULTS_MESSAGES.noRecord },
    { label: "평균 총점", value: average === null ? RESULTS_MESSAGES.noRecord : average.toFixed(2) },
    { label: "최고 등급", value: best ?? RESULTS_MESSAGES.noRecord },
  ];
  return (
    <section aria-label="결과 요약" className="grid grid-cols-2 gap-3 lg:grid-cols-4">
      {stats.map((s) => (
        <div key={s.label} className="card flex flex-col gap-1 p-5">
          <span className="text-sm text-muted">{s.label}</span>
          <span className="text-2xl font-extrabold tabular-nums">{s.value}</span>
        </div>
      ))}
    </section>
  );
}

function ResultRow({ row }: { row: Row }) {
  const { interview, posting, session } = row;
  const go = destination(interview);
  const title = posting ? (posting.jobRole ?? posting.excerpt) : RESULTS_MESSAGES.deletedPosting;
  return (
    <li className="grid gap-3 px-5 py-4 md:grid-cols-[minmax(0,1fr)_9rem_8rem_10rem] md:items-center md:gap-6">
      <div className="flex min-w-0 flex-col gap-1">
        <span className={cx("truncate font-semibold", !posting && "text-muted")}>{title}</span>
        <span className="text-xs text-muted">
          {dateFormat.format(new Date(interview.startedAt))}, 질문 {interview.questionCount}개
        </span>
      </div>
      <span className={badgeClass(STATUS_TONE[interview.status], "w-fit justify-self-start")}>{STATUS_LABEL[interview.status]}</span>
      <span className="flex items-baseline gap-2">
        {session ? (
          <>
            <span aria-label="등급" className="grid size-8 place-items-center rounded-full bg-primary text-sm font-extrabold text-white">
              {session.grade}
            </span>
            <span className="text-sm text-muted">
              총점 <span className="font-bold text-[color:var(--text)] tabular-nums">{Number(session.totalScore).toFixed(2)}</span>
            </span>
          </>
        ) : (
          <span className="text-sm text-muted">점수 없음</span>
        )}
      </span>
      <Link href={go.href} className="flex items-center gap-1 text-sm font-semibold text-primary-700 hover:underline md:justify-end">
        {go.label}
        <ChevronRight aria-hidden="true" className="size-4" />
      </Link>
    </li>
  );
}
