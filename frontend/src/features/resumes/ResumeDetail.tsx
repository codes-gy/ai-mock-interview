"use client";

import { Page, PageHeader, SplitLayout } from "@/features/layout/Page";
import { Download, ExternalLink, FileText, Trash2 } from "lucide-react";
import Link from "next/link";
import { useParams, useRouter } from "next/navigation";
import { useEffect, useId, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { InjectionWarning } from "@/features/injection/InjectionWarning";
import { type JobPostingSummary, listJobPostings } from "@/features/job-postings/api";
import { StatusBadge } from "@/features/job-postings/StatusBadge";
import { toUserMessage } from "@/lib/errors";
import { deleteResume, type GapAnalysis, getGapAnalysis, requestGapAnalysis, restartResumeAnalysis, resumeOriginalUrl } from "./api";
import { useResume } from "./useResume";
import { buttonClass } from "@/lib/ui";

export const RESUME_DETAIL_MESSAGES = {
  pending: "이력서에서 경험을 뽑고 있습니다. 잠시만 기다려 주세요.",
  failed: "경험 추출에 실패했습니다. 잠시 후 다시 분석해 주세요.",
  notFound: "이력서를 찾을 수 없습니다.",
  noExperience: "경험을 찾지 못했습니다. 이 이력서로 면접을 시작하면 공고 기반 질문으로 진행합니다. 프로젝트와 맡은 일을 적어 다시 올리면 이력서 기반 질문을 받을 수 있습니다.",
  gapPending: "공고 역량과 비교하고 있습니다.",
  gapFailed: "부족 역량 분석에 실패했습니다. 다시 분석해 주세요.",
  noPosting: "역량 분석이 끝난 공고가 없습니다. 공고를 먼저 등록하면 부족 역량을 볼 수 있습니다.",
  originalPurged: "올린 지 30일이 지나 원본 PDF를 지웠습니다. 개인정보를 가린 본문과 추출한 경험은 그대로 남아 있습니다.",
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

  if (state.kind === "loading") return <p className="p-8 text-muted">이력서를 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    return (
      <Page className="gap-4">
        <p role="alert" className="text-red-600">
          {state.notFound ? RESUME_DETAIL_MESSAGES.notFound : state.message}
        </p>
        <Link href="/resumes" className="text-sm underline">
          이력서 목록으로
        </Link>
      </Page>
    );
  }

  const resume = state.resume;
  return (
    <Page>
      <PageHeader
        title={resume.title}
        back={{ href: "/resumes", label: "이력서 목록" }}
        meta={
          <>
            <StatusBadge status={resume.analysisStatus} />
            <span>{resume.sourceType === "PDF" ? `PDF${resume.fileName ? ` (${resume.fileName})` : ""}` : "텍스트"}</span>
          </>
        }
        actions={
          <button type="button" onClick={onDelete} disabled={busy} className={buttonClass("dangerOutline", "sm")}>
            <Trash2 aria-hidden="true" className="size-4" />
            삭제
          </button>
        }
      />

      <SplitLayout
        wideAside
        asideLabel={resume.sourceType === "PDF" ? "이력서 원본" : "저장된 이력서"}
        aside={
          resume.sourceType === "PDF" ? (
            <OriginalPdf id={id} fileName={resume.fileName ?? "resume.pdf"} available={resume.originalAvailable} purged={resume.originalPurgedAt != null} />
          ) : (
            <MaskedText text={resume.maskedText} />
          )
        }
      >
        <InjectionWarning source="이력서" warning={resume.injectionWarning} />

        <section aria-label="분석 상태" role="status" aria-live="polite">
          {resume.analysisStatus === "PENDING" && (
            <p className="rounded-xl bg-amber-50 p-4 text-amber-900 dark:bg-amber-950 dark:text-amber-200">{RESUME_DETAIL_MESSAGES.pending}</p>
          )}
          {resume.analysisStatus === "FAILED" && (
            <div className="flex flex-wrap items-center gap-3 rounded-xl bg-red-50 p-4 text-red-800 dark:bg-red-950 dark:text-red-200">
              <p>{RESUME_DETAIL_MESSAGES.failed}</p>
              <button
                type="button"
                onClick={onRetry}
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

        {resume.analysisStatus === "DONE" && resume.experiences.length === 0 && (
          <p className="rounded-xl bg-zinc-50 p-4 text-sm text-zinc-700 dark:bg-zinc-900 dark:text-zinc-300">{RESUME_DETAIL_MESSAGES.noExperience}</p>
        )}
        {resume.analysisStatus === "DONE" && resume.experiences.length > 0 && (
          <section aria-labelledby="experiences-title" className="flex flex-col gap-3">
            <h2 id="experiences-title" className="text-lg font-semibold">
              추출한 경험 {resume.experiences.length}개
            </h2>
            <ul aria-label="추출한 경험" className="grid gap-3 md:grid-cols-2">
              {resume.experiences.map((e) => (
                <li key={e.id} className="card p-5">
                  <p className="font-semibold">{e.title}</p>
                  <p className="mt-1 text-sm text-muted">{e.description}</p>
                </li>
              ))}
            </ul>
          </section>
        )}

        {resume.analysisStatus === "DONE" && <GapSection resumeId={id} version={version} onPendingChange={setGapPending} />}

        {resume.sourceType === "PDF" && <MaskedText text={resume.maskedText} />}
      </SplitLayout>
    </Page>
  );
}

/** 개인정보를 가리고 저장한 이력서 글. AI에는 이 글만 보낸다 */
function MaskedText({ text }: { text: string }) {
  return (
    <section aria-labelledby="masked-title" className="card flex flex-col gap-3 p-5 sm:p-6">
      <h2 id="masked-title" className="text-lg font-semibold">
        저장된 이력서 (개인정보 가림)
      </h2>
      <pre
        aria-label="마스킹된 이력서"
        tabIndex={0}
        className="max-h-[36rem] overflow-y-auto whitespace-pre-wrap rounded-xl bg-zinc-50 p-4 font-sans text-sm leading-relaxed text-zinc-700 focus:outline-2 focus:outline-primary dark:bg-zinc-900 dark:text-zinc-300"
      >
        {text}
      </pre>
    </section>
  );
}

/**
 * 올린 PDF 원본을 그대로 보여 준다 (REQ-RES-05). 브라우저의 PDF 보기로 화면 안에 띄우고,
 * 화면 안 보기가 어려운 브라우저(휴대폰 등)를 위해 새 탭에서 열기와 내려받기를 둔다. 보관 기간이 지나면 안내만 보인다.
 */
function OriginalPdf({ id, fileName, available, purged }: { id: number; fileName: string; available: boolean; purged: boolean }) {
  const url = resumeOriginalUrl(id);
  return (
    <section aria-labelledby="original-title" className="card flex flex-col gap-4 p-5 sm:p-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="original-title" className="flex items-center gap-2 text-lg font-bold">
          <FileText aria-hidden="true" className="size-5 text-muted" />
          올린 원본
        </h2>
        {available && (
          <div className="flex gap-2">
            <a href={url} target="_blank" rel="noreferrer" className={buttonClass("secondary", "sm")}>
              <ExternalLink aria-hidden="true" className="size-4" />
              새 탭에서 열기
            </a>
            <a href={url} download={fileName} className={buttonClass("secondary", "sm")}>
              <Download aria-hidden="true" className="size-4" />
              내려받기
            </a>
          </div>
        )}
      </div>
      {available ? (
        <iframe src={url} title="이력서 원본 PDF" className="h-[80vh] min-h-[520px] w-full rounded-xl bg-zinc-100 ring-1 ring-line dark:bg-zinc-800" />
      ) : (
        purged && <p className="rounded-xl bg-zinc-50 p-4 text-sm text-zinc-700 dark:bg-zinc-800 dark:text-zinc-300">{RESUME_DETAIL_MESSAGES.originalPurged}</p>
      )}
    </section>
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
    <section aria-labelledby="gap-title" className="card flex flex-col gap-3 p-5">
      <h2 id="gap-title" className="text-lg font-semibold">
        부족 역량
      </h2>
      {postings === null && !error && <p className="text-sm text-muted">공고를 불러오고 있습니다…</p>}
      {postings !== null && postings.length === 0 && (
        <p className="text-sm text-muted">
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
              className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border p-2 text-sm dark:border-zinc-700 dark:bg-zinc-900"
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
              className={buttonClass("primary", "sm")}
            >
              부족 역량 분석
            </button>
          )}
        </div>
      )}
      {analysis?.status === "PENDING" && <p className="text-sm text-muted">{RESUME_DETAIL_MESSAGES.gapPending}</p>}
      {analysis?.status === "FAILED" && <p className="text-sm text-red-600">{RESUME_DETAIL_MESSAGES.gapFailed}</p>}
      {analysis?.status === "DONE" && (
        <ul aria-label="공고 역량별 근거" className="flex flex-col gap-2">
          {analysis.competencies.map((c) => (
            <li key={c.competencyId} className="rounded-lg border border-line p-3 text-sm">
              <p className="flex items-center gap-2 font-semibold">
                {c.competencyName}
                {c.hasEvidence ? (
                  <span className="rounded-full bg-primary-100 px-2 py-0.5 text-xs text-primary-800 dark:bg-primary-950 dark:text-primary-300">
                    근거 있음
                  </span>
                ) : (
                  <span className="rounded-full bg-amber-100 px-2 py-0.5 text-xs text-amber-800 dark:bg-amber-950 dark:text-amber-300">
                    부족 역량
                  </span>
                )}
              </p>
              {c.evidence && <p className="mt-1 text-muted">{c.evidence}</p>}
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
