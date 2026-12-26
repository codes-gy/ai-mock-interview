"use client";

import { Notice } from "@/features/layout/Notice";
import { GuideCard, Page, PageHeader, SplitLayout } from "@/features/layout/Page";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { type FormEvent, useEffect, useId, useLayoutEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { listJobPostings, type JobPostingSummary } from "@/features/job-postings/api";
import { listResumes, type ResumeSummary } from "@/features/resumes/api";
import { toUserMessage } from "@/lib/errors";
import { listInterviews, QUESTION_COUNT_DEFAULT, QUESTION_COUNT_MAX, QUESTION_COUNT_MIN, startInterview } from "./api";
import { buttonClass } from "@/lib/ui";

export const START_MESSAGES = {
  noPosting: "역량 분석이 끝난 공고가 없습니다. 먼저 공고를 등록해 주세요.",
  postingRequired: "면접에 쓸 공고를 골라 주세요.",
  questionCount: `질문 수는 ${QUESTION_COUNT_MIN}개 이상 ${QUESTION_COUNT_MAX}개 이하로 정해 주세요.`,
  noCredit: "이용권이 부족합니다. 이용권을 충전한 뒤 다시 시작해 주세요.",
  inProgress: "이미 진행 중인 면접이 있습니다. 진행 중인 면접을 끝내거나 포기한 뒤 시작할 수 있습니다.",
  rateLimited: "오늘은 면접을 더 시작할 수 없습니다. 면접은 하루 10회까지 시작할 수 있습니다 (한국 시간 자정에 초기화).",
} as const;

type Failure = { kind: "credit" } | { kind: "inProgress"; interviewId?: number } | { kind: "other"; message: string };

/** 면접 시작 (/interviews/new, REQ-ITV-01): 공고, 이력서(선택), 질문 수를 고른다 */
export function InterviewStartForm() {
  return <RequireAuth>{() => <FormContent />}</RequireAuth>;
}

function FormContent() {
  const router = useRouter();
  const [postings, setPostings] = useState<JobPostingSummary[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [postingId, setPostingId] = useState("");
  // 경험 추출이 끝난 이력서. 없거나 읽지 못하면 이력서 선택을 보여 주지 않는다 (이력서는 선택 사항)
  const [resumes, setResumes] = useState<ResumeSummary[]>([]);
  const [resumeId, setResumeId] = useState("");
  const [count, setCount] = useState(String(QUESTION_COUNT_DEFAULT));
  const [fieldError, setFieldError] = useState<{ posting?: string; count?: string }>({});
  const [failure, setFailure] = useState<Failure | null>(null);
  const [pending, setPending] = useState(false);
  // 숨겨진 이전 화면이 DOM에 남으므로(Activity) 고정 id 대신 화면마다 다른 id를 쓴다
  const ids = { posting: useId(), count: useId(), resume: useId() };

  // Next.js(cacheComponents)는 떠난 화면을 Activity로 숨겨 상태를 남긴다. 시작 후 돌아왔을 때
  // "시작하는 중"과 이전 오류가 남지 않도록 숨겨질 때 초기화한다 (node_modules/next/dist/docs의 Preserving UI state)
  useLayoutEffect(
    () => () => {
      setPending(false);
      setFailure(null);
    },
    [],
  );

  useEffect(() => {
    let active = true;
    listJobPostings()
      .then((all) => {
        if (!active) return;
        const usable = all.filter((p) => p.analysisStatus === "DONE");
        setPostings(usable);
        if (usable.length > 0) setPostingId(String(usable[0].id));
      })
      .catch((e: unknown) => active && setLoadError(toUserMessage(e)));
    listResumes()
      .then((all) => active && setResumes(all.filter((r) => r.analysisStatus === "DONE")))
      .catch(() => undefined);
    return () => {
      active = false;
    };
  }, []);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const n = Number(count);
    const next = {
      posting: postingId === "" ? START_MESSAGES.postingRequired : undefined,
      count: !Number.isInteger(n) || n < QUESTION_COUNT_MIN || n > QUESTION_COUNT_MAX ? START_MESSAGES.questionCount : undefined,
    };
    setFieldError(next);
    setFailure(null);
    if (next.posting || next.count) return;

    setPending(true);
    try {
      const accepted = await startInterview(Number(postingId), n, resumeId === "" ? undefined : Number(resumeId));
      router.push(`/interviews/${accepted.id}`);
    } catch (e) {
      const code = (e as { code?: string } | undefined)?.code;
      if (code === "CREDIT_INSUFFICIENT") setFailure({ kind: "credit" });
      else if (code === "INVALID_STATE") {
        const running = await listInterviews()
          .then((list) => list.find((i) => i.status === "IN_PROGRESS")?.id)
          .catch(() => undefined);
        setFailure({ kind: "inProgress", interviewId: running });
      } else if (code === "RATE_LIMITED") {
        // 하루 시작 횟수와 서비스 전체 AI 사용량이 같은 코드를 쓴다. 서버가 알려 준 이유를 먼저 보여 준다
        setFailure({ kind: "other", message: (e as { detail?: string }).detail || START_MESSAGES.rateLimited });
      }
      else setFailure({ kind: "other", message: toUserMessage(e) });
      setPending(false);
    }
  }

  return (
    <Page>
      <PageHeader
        title="면접 시작"
        back={{ href: "/dashboard", label: "대시보드" }}
        description="시작하면 이용권 1개를 씁니다. 질문을 만들지 못하면 자동으로 돌려드립니다."
      />
      <SplitLayout
        asideLabel="면접 진행 안내"
        sticky
        aside={
          <GuideCard
            title="면접은 이렇게 진행됩니다"
            items={[
              { title: "질문 만들기", body: "고른 공고의 역량과 이력서 경험으로 질문을 만듭니다. 질문은 글과 음성으로 함께 나옵니다." },
              { title: "음성으로 답하기", body: "질문을 읽어 준 뒤 녹음이 시작됩니다. 필요하면 글로 답할 수도 있습니다. 질문마다 3분 안에 답합니다." },
              { title: "꼬리 질문", body: "답변에 따라 질문마다 꼬리 질문이 최대 2개 이어집니다." },
              { title: "리포트", body: "끝나면 역량별 점수와 질문별 피드백을 리포트로 받습니다." },
            ]}
          />
        }
      >

        {loadError && (
          <p role="alert" className="text-danger">
            {loadError}
          </p>
        )}
        {postings === null && !loadError && <p className="text-muted">공고를 불러오고 있습니다…</p>}
        {postings !== null && postings.length === 0 && (
          <div className="flex flex-col gap-2 rounded-xl bg-zinc-50 p-4 dark:bg-zinc-900">
            <p>{START_MESSAGES.noPosting}</p>
            <Link href="/job-postings/new" className="text-sm font-semibold text-primary-700 hover:underline">
              공고 등록
            </Link>
          </div>
        )}

        {postings !== null && postings.length > 0 && (
          <form onSubmit={onSubmit} noValidate className="card flex flex-col gap-5 p-6 sm:p-8">
            <div className="flex flex-col gap-1">
              <label htmlFor={ids.posting} className="font-medium">
                공고
              </label>
              <select
                id={ids.posting}
                value={postingId}
                onChange={(e) => setPostingId(e.target.value)}
                aria-invalid={fieldError.posting ? true : undefined}
                className="rounded-xl border border-zinc-200 bg-zinc-50 px-4 py-3 focus:border-primary focus:bg-white focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:focus:bg-zinc-900"
              >
                {postings.map((p) => (
                  <option key={p.id} value={p.id}>
                    {p.excerpt}
                    {p.jobRole ? ` (${p.jobRole})` : ""}
                  </option>
                ))}
              </select>
              {fieldError.posting && <p className="text-sm text-danger">{fieldError.posting}</p>}
            </div>

            {resumes.length > 0 && (
              <div className="flex flex-col gap-1">
                <label htmlFor={ids.resume} className="font-medium">
                  이력서 (선택)
                </label>
                <select
                  id={ids.resume}
                  value={resumeId}
                  onChange={(e) => setResumeId(e.target.value)}
                  aria-describedby={`${ids.resume}-hint`}
                  className="rounded-xl border border-zinc-200 bg-zinc-50 px-4 py-3 focus:border-primary focus:bg-white focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:focus:bg-zinc-900"
                >
                  <option value="">이력서 없이</option>
                  {resumes.map((r) => (
                    <option key={r.id} value={r.id}>
                      {r.title}
                    </option>
                  ))}
                </select>
                <p id={`${ids.resume}-hint`} className="text-sm text-muted">
                  이력서를 고르면 질문의 40% 이상을 이력서 경험에서, 1개 이상을 이력서에 없는 공고 역량에서 묻습니다.
                </p>
              </div>
            )}

            <div className="flex flex-col gap-1">
              <label htmlFor={ids.count} className="font-medium">
                질문 수
              </label>
              <input
                id={ids.count}
                type="number"
                inputMode="numeric"
                min={QUESTION_COUNT_MIN}
                max={QUESTION_COUNT_MAX}
                value={count}
                onChange={(e) => setCount(e.target.value)}
                aria-invalid={fieldError.count ? true : undefined}
                aria-describedby={fieldError.count ? `${ids.count}-error` : `${ids.count}-hint`}
                className="w-32 rounded-xl border border-zinc-200 bg-zinc-50 px-4 py-3 focus:border-primary focus:bg-white focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:focus:bg-zinc-900"
              />
              {fieldError.count ? (
                <p id={`${ids.count}-error`} className="text-sm text-danger">
                  {fieldError.count}
                </p>
              ) : (
                <p id={`${ids.count}-hint`} className="text-sm text-muted">
                  {QUESTION_COUNT_MIN}–{QUESTION_COUNT_MAX}개, 질문마다 꼬리 질문이 최대 2개 붙습니다.
                </p>
              )}
            </div>

            {failure && (
              <Notice tone="critical" role="alert">
                {failure.kind === "credit" && (
                  <>
                    <p>{START_MESSAGES.noCredit}</p>
                    <Link href="/credits" className="text-sm font-semibold text-primary-700 hover:underline">
                      이용권 보기
                    </Link>
                  </>
                )}
                {failure.kind === "inProgress" && (
                  <>
                    <p>{START_MESSAGES.inProgress}</p>
                    {failure.interviewId && (
                      <Link href={`/interviews/${failure.interviewId}`} className="text-sm font-semibold text-primary-700 hover:underline">
                        진행 중인 면접 이어하기
                      </Link>
                    )}
                  </>
                )}
                {failure.kind === "other" && <p>{failure.message}</p>}
              </Notice>
            )}

            <button
              type="submit"
              disabled={pending}
              className={buttonClass("primary", "md", "self-start")}
            >
              {pending ? "시작하는 중…" : "면접 시작"}
            </button>
          </form>
        )}
      </SplitLayout>
    </Page>
  );
}
