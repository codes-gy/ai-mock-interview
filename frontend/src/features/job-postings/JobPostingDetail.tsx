"use client";

import { BackLink } from "@/features/layout/BackLink";
import { ExternalLink, Link2 } from "lucide-react";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { InjectionWarning } from "@/features/injection/InjectionWarning";
import { toUserMessage } from "@/lib/errors";
import { deleteJobPosting, type JobPostingDetail as Detail, restartAnalysis } from "./api";
import { StatusBadge } from "./StatusBadge";
import { useJobPosting } from "./useJobPosting";
import { buttonClass } from "@/lib/ui";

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

  if (state.kind === "loading") return <p className="p-8 text-muted">공고를 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    return (
      <main className="mx-auto flex w-full max-w-3xl flex-col gap-4 px-5 py-10">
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
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-5 py-10">
      <header className="flex flex-col gap-2">
        <BackLink href="/job-postings">공고 목록</BackLink>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h1 className="text-2xl font-bold">공고 상세</h1>
          <button type="button" onClick={onDelete} disabled={busy} className="text-sm text-red-600 underline disabled:opacity-60">
            삭제
          </button>
        </div>
        <p className="flex flex-wrap items-center gap-2 text-sm text-muted">
          <StatusBadge status={posting.analysisStatus} />
          {posting.jobRole && <span>{posting.jobRole}</span>}
          {posting.yearsOfExperience != null && <span>{posting.yearsOfExperience}년차</span>}
        </p>
      </header>

      <InjectionWarning source="공고" warning={posting.injectionWarning} />

      <section aria-label="분석 상태" role="status" aria-live="polite">
        {posting.analysisStatus === "PENDING" && (
          <p className="rounded-xl bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{DETAIL_MESSAGES.pending}</p>
        )}
        {posting.analysisStatus === "FAILED" && (
          <div className="flex flex-wrap items-center gap-3 rounded-xl bg-red-50 p-4 text-red-800 dark:bg-red-950 dark:text-red-200">
            <p>{DETAIL_MESSAGES.failed}</p>
            <button
              type="button"
              onClick={() => onRetry(posting)}
              disabled={busy}
              className={buttonClass("danger", "sm")}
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
          <ul aria-label="요구 역량" className="flex flex-col gap-3">
            {posting.competencies.map((c) => (
              <li key={c.id} className="card p-5">
                <p className="flex items-center justify-between gap-2">
                  <span className="font-semibold">{c.name}</span>
                  <span className="text-sm text-muted">중요도 {c.weight}</span>
                </p>
                <p className="mt-1 text-sm text-muted">{c.description}</p>
              </li>
            ))}
          </ul>
        </section>
      )}

      <PostingSource sourceUrl={posting.sourceUrl} rawText={posting.rawText} />
    </main>
  );
}

/** http, https 주소의 호스트 이름. 주소가 아니면 null(링크를 그리지 않는다) */
function hostOf(url: string): string | null {
  try {
    const parsed = new URL(url);
    return parsed.protocol === "http:" || parsed.protocol === "https:" ? parsed.hostname : null;
  } catch {
    return null;
  }
}

/**
 * 공고 원문 (ADR-017): 사용자가 넣은 원문 공고 링크와 서버가 그 페이지에서 읽어 온 본문을 함께 보여 준다.
 * 주소 등록 전에 본문으로 등록한 공고는 본문만 보여 준다.
 */
function PostingSource({ sourceUrl, rawText }: { sourceUrl?: string | null; rawText: string }) {
  const host = sourceUrl ? hostOf(sourceUrl) : null;
  return (
    <section aria-labelledby="posting-source-title" className="card flex flex-col gap-3 p-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="posting-source-title" className="text-lg font-semibold">
          {host ? "공고 원문" : "공고 본문"}
        </h2>
        {host && sourceUrl && (
          <a href={sourceUrl} target="_blank" rel="noopener noreferrer" className={buttonClass("secondary", "sm")}>
            <ExternalLink aria-hidden="true" className="size-4" />
            원문 공고 열기<span className="sr-only"> (새 탭)</span>
          </a>
        )}
      </div>
      {host && sourceUrl && (
        <p className="flex min-w-0 items-center gap-1.5 text-sm text-muted">
          <Link2 aria-hidden="true" className="size-4 shrink-0" />
          <span>{host}</span>
          <span className="min-w-0 truncate text-xs" title={sourceUrl}>
            {sourceUrl.slice(sourceUrl.indexOf(host) + host.length)}
          </span>
        </p>
      )}
      <details className="rounded-xl border border-line px-4 py-3">
        <summary className="cursor-pointer text-sm font-medium">{host ? "읽어 온 공고 본문" : "본문 펼쳐 보기"}</summary>
        <p className="mt-3 whitespace-pre-wrap text-sm text-zinc-700 dark:text-zinc-300">{rawText}</p>
      </details>
    </section>
  );
}
