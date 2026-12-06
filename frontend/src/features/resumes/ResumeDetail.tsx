"use client";

import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useEffect, useId, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { InjectionWarning } from "@/features/injection/InjectionWarning";
import { type JobPostingSummary, listJobPostings } from "@/features/job-postings/api";
import { StatusBadge } from "@/features/job-postings/StatusBadge";
import { toUserMessage } from "@/lib/errors";
import { deleteResume, type GapAnalysis, getGapAnalysis, requestGapAnalysis, restartResumeAnalysis } from "./api";
import { useResume } from "./useResume";

export const RESUME_DETAIL_MESSAGES = {
  pending: "이력서에서 경험을 뽑고 있습니다. 잠시만 기다려 주세요.",
  failed: "경험 추출에 실패했습니다. 잠시 후 다시 분석해 주세요.",
  notFound: "이력서를 찾을 수 없습니다.",
  noExperience: "경험을 찾지 못했습니다. 이 이력서로 면접을 시작하면 공고 기반 질문으로 진행합니다. 프로젝트와 맡은 일을 적어 다시 올리면 이력서 기반 질문을 받을 수 있습니다.",
  gapPending: "공고 역량과 비교하고 있습니다.",
  gapFailed: "부족 역량 분석에 실패했습니다. 다시 분석해 주세요.",
  noPosting: "역량 분석이 끝난 공고가 없습니다. 공고를 먼저 등록하면 부족 역량을 볼 수 있습니다.",
} as const;

/** /resumes/[id] 경로에서 id를 읽는다 */
export function ResumeDetailRoute() {
  const params = useParams<{ id: string }>();
  const id = Number(params.id);
  if (!Number.isInteger(id) || id <= 0) {
    return (
      <p role="alert" className="p-8 text-red-600">
        {RESUME_DETAIL_MESSAGES.notFound}
      </p>
    );
  }
  return <ResumeDetailView id={id} />;
}

/** 이력서 상세 (REQ-RES-01–03): 마스킹된 본문, 추출한 경험, 인젝션 경고, 공고와 비교한 부족 역량 */
export function ResumeDetailView({ id }: { id: number }) {
  return <RequireAuth>{() => <DetailContent id={id} />}</RequireAuth>;
}

function DetailContent({ id }: { id: number }) {
  const router = useRouter();
  const [gapPending, setGapPending] = useState(false);
  const { state, version, setResume } = useResume(id, gapPending);
  const [busy, setBusy] = useState(false);
  const [actionError, setActionError] = useState<string | null>(null);

  async function onRetry() {
    setBusy(true);
    setActionError(null);
    try {
      const accepted = await restartResumeAnalysis(id);
      if (state.kind === "ok") setResume({ ...state.resume, analysisStatus: accepted.analysisStatus, experiences: [] });
    } catch (e) {
      setActionError(toUserMessage(e));
    } finally {
      setBusy(false);
    }
  }

  async function onDelete() {
    if (!window.confirm("이 이력서를 삭제할까요?")) return;
    setBusy(true);
    try {
      await deleteResume(id);
      router.replace("/resumes");
    } catch (e) {
      setActionError(toUserMessage(e));
      setBusy(false);
    }
  }

  if (state.kind === "loading") return <p className="p-8 text-zinc-500">이력서를 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    return (
      <main className="mx-auto flex w-full max-w-3xl flex-col gap-4 px-4 py-12">
        <p role="alert" className="text-red-600">
          {state.notFound ? RESUME_DETAIL_MESSAGES.notFound : state.message}
        </p>
        <Link href="/resumes" className="text-sm underline">
          이력서 목록으로
        </Link>
      </main>
    );
  }

  const resume = state.resume;
  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-2">
        <Link href="/resumes" className="text-sm text-zinc-500 underline">
          이력서 목록
        </Link>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h1 className="font-serif text-3xl font-bold tracking-tight">{resume.title}</h1>
          <button type="button" onClick={onDelete} disabled={busy} className="text-sm text-red-600 underline disabled:opacity-60">
            삭제
          </button>
        </div>
        <p className="flex flex-wrap items-center gap-2 text-sm text-zinc-500">
          <StatusBadge status={resume.analysisStatus} />
          <span>{resume.sourceType === "PDF" ? `PDF${resume.fileName ? ` (${resume.fileName})` : ""}` : "텍스트"}</span>
        </p>
      </header>

      <InjectionWarning source="이력서" warning={resume.injectionWarning} />

      <section aria-label="분석 상태" role="status" aria-live="polite">
        {resume.analysisStatus === "PENDING" && (
          <p className="rounded-lg bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{RESUME_DETAIL_MESSAGES.pending}</p>
        )}
        {resume.analysisStatus === "FAILED" && (
          <div className="flex flex-wrap items-center gap-3 rounded-lg bg-red-50 p-4 text-red-800 dark:bg-red-950 dark:text-red-200">
            <p>{RESUME_DETAIL_MESSAGES.failed}</p>
            <button
              type="button"
              onClick={onRetry}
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

      {resume.analysisStatus === "DONE" && resume.experiences.length === 0 && (
        <p className="rounded-lg bg-zinc-50 p-4 text-sm text-zinc-700 dark:bg-zinc-900 dark:text-zinc-300">{RESUME_DETAIL_MESSAGES.noExperience}</p>
      )}
      {resume.analysisStatus === "DONE" && resume.experiences.length > 0 && (
        <section aria-labelledby="experiences-title" className="flex flex-col gap-3">
          <h2 id="experiences-title" className="text-lg font-semibold">
            추출한 경험 {resume.experiences.length}개
          </h2>
          <ul aria-label="추출한 경험" className="flex flex-col divide-y divide-zinc-200 border-y border-zinc-200 dark:divide-zinc-800 dark:border-zinc-800">
            {resume.experiences.map((e) => (
              <li key={e.id} className="py-4">
                <p className="font-semibold">{e.title}</p>
                <p className="mt-1 text-sm text-zinc-600 dark:text-zinc-400">{e.description}</p>
              </li>
            ))}
          </ul>
        </section>
      )}

      {resume.analysisStatus === "DONE" && <GapSection resumeId={id} version={version} onPendingChange={setGapPending} />}

      <section aria-labelledby="masked-title" className="flex flex-col gap-2">
        <h2 id="masked-title" className="text-lg font-semibold">
          저장된 이력서 (개인정보 가림)
        </h2>
        <pre
          aria-label="마스킹된 이력서"
          className="whitespace-pre-wrap rounded-xl bg-zinc-50 p-4 font-sans text-sm text-zinc-700 dark:bg-zinc-900 dark:text-zinc-300"
        >
          {resume.maskedText}
        </pre>
      </section>
    </main>
  );
}

/** 공고를 골라 부족 역량을 분석한다 (REQ-RES-03). 결과는 공고 역량마다 근거 유무 */
function GapSection({ resumeId, version, onPendingChange }: { resumeId: number; version: number; onPendingChange: (p: boolean) => void }) {
  const selectId = useId();
  const [postings, setPostings] = useState<JobPostingSummary[] | null>(null);
  const [postingId, setPostingId] = useState("");
  const [analysis, setAnalysis] = useState<GapAnalysis | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);

  useEffect(() => {
    let active = true;
    listJobPostings()
      .then((all) => {
        if (!active) return;
        const usable = all.filter((p) => p.analysisStatus === "DONE");
        setPostings(usable);
        if (usable.length > 0) setPostingId((current) => current || String(usable[0].id));
      })
      .catch((e: unknown) => active && setError(toUserMessage(e)));
    return () => {
      active = false;
    };
  }, []);

  // 고른 공고의 이전 결과를 읽는다. SSE 이벤트로 상세가 다시 읽히면(version) 결과도 다시 읽는다
  useEffect(() => {
    if (postingId === "") return;
    let active = true;
    getGapAnalysis(resumeId, Number(postingId))
      .then((result) => active && setAnalysis(result))
      .catch((e: unknown) => active && setError(toUserMessage(e)));
    return () => {
      active = false;
    };
  }, [resumeId, postingId, version]);

  useEffect(() => onPendingChange(analysis?.status === "PENDING"), [analysis, onPendingChange]);

  async function onAnalyze() {
    setBusy(true);
    setError(null);
    try {
      setAnalysis(await requestGapAnalysis(resumeId, Number(postingId)));
    } catch (e) {
      setError(toUserMessage(e));
    } finally {
      setBusy(false);
    }
  }

  return (
    <section aria-labelledby="gap-title" className="flex flex-col gap-3 border-t border-zinc-300 pt-5 dark:border-zinc-700">
      <h2 id="gap-title" className="text-lg font-semibold">
        부족 역량
      </h2>
      {postings === null && !error && <p className="text-sm text-zinc-500">공고를 불러오고 있습니다…</p>}
      {postings !== null && postings.length === 0 && (
        <p className="text-sm text-zinc-500">
          {RESUME_DETAIL_MESSAGES.noPosting}{" "}
          <Link href="/job-postings/new" className="underline">
            공고 등록
          </Link>
        </p>
      )}
      {postings !== null && postings.length > 0 && (
        <div className="flex flex-wrap items-end gap-2">
          <div className="flex flex-col gap-1">
            <label htmlFor={selectId} className="text-sm font-medium">
              비교할 공고
            </label>
            <select
              id={selectId}
              value={postingId}
              onChange={(e) => {
                setAnalysis(null);
                setPostingId(e.target.value);
              }}
              className="rounded-lg border border-zinc-300 p-2 text-sm dark:border-zinc-700 dark:bg-zinc-900"
            >
              {postings.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.excerpt}
                </option>
              ))}
            </select>
          </div>
          {analysis?.status !== "DONE" && (
            <button
              type="button"
              onClick={onAnalyze}
              disabled={busy || analysis?.status === "PENDING"}
              className="rounded-lg bg-zinc-900 px-3 py-2 text-sm font-semibold text-white disabled:opacity-60 dark:bg-zinc-100 dark:text-zinc-900"
            >
              부족 역량 분석
            </button>
          )}
        </div>
      )}
      {analysis?.status === "PENDING" && <p className="text-sm text-zinc-500">{RESUME_DETAIL_MESSAGES.gapPending}</p>}
      {analysis?.status === "FAILED" && <p className="text-sm text-red-600">{RESUME_DETAIL_MESSAGES.gapFailed}</p>}
      {analysis?.status === "DONE" && (
        <ul aria-label="공고 역량별 근거" className="flex flex-col gap-2">
          {analysis.competencies.map((c) => (
            <li key={c.competencyId} className="rounded-lg border border-zinc-200 p-3 text-sm dark:border-zinc-800">
              <p className="flex items-center gap-2 font-semibold">
                {c.competencyName}
                {c.hasEvidence ? (
                  <span className="rounded-full bg-emerald-100 px-2 py-0.5 text-xs text-emerald-800 dark:bg-emerald-950 dark:text-emerald-300">
                    근거 있음
                  </span>
                ) : (
                  <span className="rounded-full bg-amber-100 px-2 py-0.5 text-xs text-amber-800 dark:bg-amber-950 dark:text-amber-300">
                    부족 역량
                  </span>
                )}
              </p>
              {c.evidence && <p className="mt-1 text-zinc-600 dark:text-zinc-400">{c.evidence}</p>}
            </li>
          ))}
        </ul>
      )}
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
    </section>
  );
}
