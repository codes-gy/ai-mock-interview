"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { type FormEvent, useEffect, useId, useLayoutEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { listJobPostings, type JobPostingSummary } from "@/features/job-postings/api";
import { toUserMessage } from "@/lib/errors";
import { listInterviews, QUESTION_COUNT_DEFAULT, QUESTION_COUNT_MAX, QUESTION_COUNT_MIN, startInterview } from "./api";

export const START_MESSAGES = {
  noPosting: "역량 분석이 끝난 공고가 없습니다. 먼저 공고를 등록해 주세요.",
  postingRequired: "면접에 쓸 공고를 골라 주세요.",
  questionCount: `질문 수는 ${QUESTION_COUNT_MIN}개 이상 ${QUESTION_COUNT_MAX}개 이하로 정해 주세요.`,
  noCredit: "이용권이 부족합니다. 이용권을 충전한 뒤 다시 시작해 주세요.",
  inProgress: "이미 진행 중인 면접이 있습니다. 진행 중인 면접을 끝내거나 포기한 뒤 시작할 수 있습니다.",
  rateLimited: "오늘은 면접을 더 시작할 수 없습니다. 면접은 하루 10회까지 시작할 수 있습니다 (한국 시간 자정에 초기화).",
} as const;

type Failure = { kind: "credit" } | { kind: "inProgress"; interviewId?: number } | { kind: "other"; message: string };

/** 면접 시작 (/interviews/new, REQ-ITV-01): 공고와 질문 수를 고른다. 이력서 선택은 이력서 기능(#14)에서 붙인다 */
export function InterviewStartForm() {
  return <RequireAuth>{() => <FormContent />}</RequireAuth>;
}

function FormContent() {
  const router = useRouter();
  const [postings, setPostings] = useState<JobPostingSummary[] | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [postingId, setPostingId] = useState("");
  const [count, setCount] = useState(String(QUESTION_COUNT_DEFAULT));
  const [fieldError, setFieldError] = useState<{ posting?: string; count?: string }>({});
  const [failure, setFailure] = useState<Failure | null>(null);
  const [pending, setPending] = useState(false);
  // 숨겨진 이전 화면이 DOM에 남으므로(Activity) 고정 id 대신 화면마다 다른 id를 쓴다
  const ids = { posting: useId(), count: useId() };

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
      const accepted = await startInterview(Number(postingId), n);
      router.push(`/interviews/${accepted.id}`);
    } catch (e) {
      const code = (e as { code?: string } | undefined)?.code;
      if (code === "CREDIT_INSUFFICIENT") setFailure({ kind: "credit" });
      else if (code === "INVALID_STATE") {
        const running = await listInterviews()
          .then((list) => list.find((i) => i.status === "IN_PROGRESS")?.id)
          .catch(() => undefined);
        setFailure({ kind: "inProgress", interviewId: running });
      } else if (code === "RATE_LIMITED") setFailure({ kind: "other", message: START_MESSAGES.rateLimited });
      else setFailure({ kind: "other", message: toUserMessage(e) });
      setPending(false);
    }
  }

  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-2">
        <Link href="/dashboard" className="text-sm text-zinc-500 underline">
          대시보드
        </Link>
        <h1 className="text-2xl font-bold">면접 시작</h1>
        <p className="text-sm text-zinc-500">시작하면 이용권 1개를 씁니다. 질문을 만들지 못하면 자동으로 돌려드립니다.</p>
      </header>

      {loadError && (
        <p role="alert" className="text-red-600">
          {loadError}
        </p>
      )}
      {postings === null && !loadError && <p className="text-zinc-500">공고를 불러오고 있습니다…</p>}
      {postings !== null && postings.length === 0 && (
        <div className="flex flex-col gap-2 rounded-lg bg-zinc-50 p-4 dark:bg-zinc-900">
          <p>{START_MESSAGES.noPosting}</p>
          <Link href="/job-postings/new" className="text-sm font-semibold underline">
            공고 등록
          </Link>
        </div>
      )}

      {postings !== null && postings.length > 0 && (
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-5">
          <div className="flex flex-col gap-1">
            <label htmlFor={ids.posting} className="font-medium">
              공고
            </label>
            <select
              id={ids.posting}
              value={postingId}
              onChange={(e) => setPostingId(e.target.value)}
              aria-invalid={fieldError.posting ? true : undefined}
              className="rounded-lg border border-zinc-300 p-2 dark:border-zinc-700 dark:bg-zinc-900"
            >
              {postings.map((p) => (
                <option key={p.id} value={p.id}>
                  {p.excerpt}
                  {p.jobRole ? ` (${p.jobRole})` : ""}
                </option>
              ))}
            </select>
            {fieldError.posting && <p className="text-sm text-red-600">{fieldError.posting}</p>}
          </div>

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
              className="w-32 rounded-lg border border-zinc-300 p-2 dark:border-zinc-700 dark:bg-zinc-900"
            />
            {fieldError.count ? (
              <p id={`${ids.count}-error`} className="text-sm text-red-600">
                {fieldError.count}
              </p>
            ) : (
              <p id={`${ids.count}-hint`} className="text-sm text-zinc-500">
                {QUESTION_COUNT_MIN}–{QUESTION_COUNT_MAX}개, 질문마다 꼬리 질문이 최대 2개 붙습니다.
              </p>
            )}
          </div>

          {failure && (
            <div role="alert" className="flex flex-col gap-2 rounded-lg bg-red-50 p-4 text-red-800 dark:bg-red-950 dark:text-red-200">
              {failure.kind === "credit" && (
                <>
                  <p>{START_MESSAGES.noCredit}</p>
                  <Link href="/credits" className="text-sm font-semibold underline">
                    이용권 보기
                  </Link>
                </>
              )}
              {failure.kind === "inProgress" && (
                <>
                  <p>{START_MESSAGES.inProgress}</p>
                  {failure.interviewId && (
                    <Link href={`/interviews/${failure.interviewId}`} className="text-sm font-semibold underline">
                      진행 중인 면접 이어하기
                    </Link>
                  )}
                </>
              )}
              {failure.kind === "other" && <p>{failure.message}</p>}
            </div>
          )}

          <button
            type="submit"
            disabled={pending}
            className="self-start rounded-lg bg-zinc-900 px-4 py-2 font-semibold text-white disabled:opacity-60 dark:bg-zinc-100 dark:text-zinc-900"
          >
            {pending ? "시작하는 중…" : "면접 시작"}
          </button>
        </form>
      )}
    </main>
  );
}
