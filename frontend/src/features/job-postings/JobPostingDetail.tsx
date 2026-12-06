"use client";

import { Page, PageHeader, SplitLayout } from "@/features/layout/Page";
import { ExternalLink, Link2, Trash2 } from "lucide-react";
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
      <Page className="gap-4">
        <p role="alert" className="text-red-600">
          {state.notFound ? DETAIL_MESSAGES.notFound : state.message}
        </p>
        <Link href="/job-postings" className="text-sm underline">
          공고 목록으로
        </Link>
      </Page>
    );
  }

  const posting = state.posting;
  return (
    <Page>
      <PageHeader
        title="공고 상세"
        back={{ href: "/job-postings", label: "공고 목록" }}
        meta={
          <>
            <StatusBadge status={posting.analysisStatus} />
            {posting.jobRole && <span>{posting.jobRole}</span>}
            {posting.yearsOfExperience != null && <span>{posting.yearsOfExperience}년차</span>}
          </>
        }
        actions={
          <button type="button" onClick={onDelete} disabled={busy} className={buttonClass("dangerOutline", "sm")}>
            <Trash2 aria-hidden="true" className="size-4" />
            삭제
          </button>
        }
      />

      <SplitLayout wideAside asideLabel="공고 원문" aside={<PostingSource sourceUrl={posting.sourceUrl} rawText={posting.rawText} />}>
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
            <ul aria-label="요구 역량" className="grid gap-3 md:grid-cols-2">
              {posting.competencies.map((c) => (
                <li key={c.id} className="card flex flex-col gap-3 p-5">
                  <p className="flex items-center justify-between gap-2">
                    <span className="font-semibold">{c.name}</span>
                    <span className="text-sm font-semibold text-primary-700 tabular-nums dark:text-primary-300">중요도 {c.weight}</span>
                  </p>
                  {/* 중요도 막대(0~100). 값은 옆의 글자로도 읽힌다 */}
                  <span aria-hidden="true" className="h-1.5 overflow-hidden rounded-full bg-zinc-100 dark:bg-zinc-800">
                    <span className="block h-full rounded-full bg-primary" style={{ width: `${Math.min(100, Math.max(0, c.weight))}%` }} />
                  </span>
                  <p className="text-sm leading-relaxed text-muted">{c.description}</p>
                </li>
              ))}
            </ul>
          </section>
        )}
      </SplitLayout>
    </Page>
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
      <div className="flex flex-col gap-2">
        {host && <h3 className="text-sm font-semibold">읽어 온 공고 본문</h3>}
        {/* 긴 본문은 이 칸 안에서 스크롤한다. 키보드로도 스크롤할 수 있게 초점을 받는다 */}
        <div
          tabIndex={0}
          role="region"
          aria-label="본문 전체 (스크롤)"
          className="max-h-[36rem] overflow-y-auto rounded-xl border border-line bg-zinc-50 px-4 py-3 focus:outline-2 focus:outline-primary dark:bg-zinc-900"
        >
          <p className="whitespace-pre-wrap text-sm leading-relaxed text-zinc-700 dark:text-zinc-300">{rawText}</p>
        </div>
      </div>
    </section>
  );
}
