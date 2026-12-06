"use client";

import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { InjectionWarning } from "@/features/injection/InjectionWarning";
import { toUserMessage } from "@/lib/errors";
import { deleteJobPosting, type JobPostingDetail as Detail, restartAnalysis } from "./api";
import { StatusBadge } from "./StatusBadge";
import { useJobPosting } from "./useJobPosting";

export const DETAIL_MESSAGES = {
  pending: "공고에서 면접으로 확인할 역량을 뽑고 있습니다. 잠시만 기다려 주세요.",
  failed: "역량 분석에 실패했습니다. 잠시 후 다시 분석해 주세요.",
  notFound: "공고를 찾을 수 없습니다.",
} as const;

/** /job-postings/[id] 경로에서 id를 읽는다 */
export function JobPostingDetailRoute() {
  const params = useParams<{ id: string }>();
  const id = Number(params.id);
  if (!Number.isInteger(id) || id <= 0) {
    return (
      <p role="alert" className="p-8 text-red-600">
        {DETAIL_MESSAGES.notFound}
      </p>
    );
  }
  return <JobPostingDetail id={id} />;
}

/** 공고 상세: 분석 중, 완료(역량 목록), 실패(다시 분석) 상태를 보여 준다. */
export function JobPostingDetail({ id }: { id: number }) {
  return <RequireAuth>{() => <DetailContent id={id} />}</RequireAuth>;
}

function DetailContent({ id }: { id: number }) {
  const router = useRouter();
  const { state, setPosting } = useJobPosting(id);
  const [actionError, setActionError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  async function onRetry(posting: Detail) {
    setBusy(true);
    setActionError(null);
    try {
      const accepted = await restartAnalysis(id);
      setPosting({ ...posting, analysisStatus: accepted.analysisStatus, competencies: [] });
    } catch (e) {
      setActionError(toUserMessage(e));
    } finally {
      setBusy(false);
    }
  }

  async function onDelete() {
    if (!window.confirm("이 공고를 삭제할까요?")) return;
    setBusy(true);
    try {
      await deleteJobPosting(id);
      router.replace("/job-postings");
    } catch (e) {
      setActionError(toUserMessage(e));
      setBusy(false);
    }
  }

  if (state.kind === "loading") return <p className="p-8 text-zinc-500">공고를 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    return (
      <main className="mx-auto flex w-full max-w-3xl flex-col gap-4 px-4 py-12">
        <p role="alert" className="text-red-600">
          {state.notFound ? DETAIL_MESSAGES.notFound : state.message}
        </p>
        <Link href="/job-postings" className="text-sm underline">
          공고 목록으로
        </Link>
      </main>
    );
  }

  const posting = state.posting;
  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-2">
        <Link href="/job-postings" className="text-sm text-zinc-500 underline">
          공고 목록
        </Link>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h1 className="font-serif text-3xl font-bold tracking-tight">공고 상세</h1>
          <button type="button" onClick={onDelete} disabled={busy} className="text-sm text-red-600 underline disabled:opacity-60">
            삭제
          </button>
        </div>
        <p className="flex flex-wrap items-center gap-2 text-sm text-zinc-500">
          <StatusBadge status={posting.analysisStatus} />
          {posting.jobRole && <span>{posting.jobRole}</span>}
          {posting.yearsOfExperience != null && <span>{posting.yearsOfExperience}년차</span>}
        </p>
      </header>

      <InjectionWarning source="공고" warning={posting.injectionWarning} />

      <section aria-label="분석 상태" role="status" aria-live="polite">
        {posting.analysisStatus === "PENDING" && (
          <p className="rounded-lg bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{DETAIL_MESSAGES.pending}</p>
        )}
        {posting.analysisStatus === "FAILED" && (
          <div className="flex flex-wrap items-center gap-3 rounded-lg bg-red-50 p-4 text-red-800 dark:bg-red-950 dark:text-red-200">
            <p>{DETAIL_MESSAGES.failed}</p>
            <button
              type="button"
              onClick={() => onRetry(posting)}
              disabled={busy}
              className="rounded-lg bg-red-700 px-3 py-1.5 text-sm font-semibold text-white disabled:opacity-60"
            >
              다시 분석
            </button>
          </div>
        )}
      </section>
      {actionError && (
        <p role="alert" className="text-sm text-red-600">
          {actionError}
        </p>
      )}

      {posting.analysisStatus === "DONE" && (
        <section aria-labelledby="competencies-title" className="flex flex-col gap-3">
          <h2 id="competencies-title" className="text-lg font-semibold">
            요구 역량 {posting.competencies.length}개
          </h2>
          <ul aria-label="요구 역량" className="flex flex-col divide-y divide-zinc-200 border-y border-zinc-200 dark:divide-zinc-800 dark:border-zinc-800">
            {posting.competencies.map((c) => (
              <li key={c.id} className="py-4">
                <p className="flex items-center justify-between gap-2">
                  <span className="font-semibold">{c.name}</span>
                  <span className="text-sm text-zinc-500">중요도 {c.weight}</span>
                </p>
                <p className="mt-1 text-sm text-zinc-600 dark:text-zinc-400">{c.description}</p>
              </li>
            ))}
          </ul>
        </section>
      )}

      <details className="rounded-lg bg-zinc-50 p-4 dark:bg-zinc-900">
        <summary className="cursor-pointer text-sm font-medium">공고 본문 보기</summary>
        <p className="mt-3 whitespace-pre-wrap text-sm text-zinc-700 dark:text-zinc-300">{posting.rawText}</p>
      </details>
    </main>
  );
}
