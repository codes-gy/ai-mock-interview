"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { type FormEvent, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { toUserMessage } from "@/lib/errors";
import { SAMPLE_JOB_POSTING } from "@/features/demo/samples";
import { registerJobPosting } from "./api";
import {
  countChars,
  JOB_ROLE_MAX_LENGTH,
  TEXT_MAX_LENGTH,
  TEXT_MIN_LENGTH,
  validateJobPostingText,
  validateJobRole,
  validateYears,
} from "./validation";

type Errors = { rawText?: string; jobRole?: string; years?: string };

/** 공고 등록 (/job-postings/new). 등록하면 상세 화면으로 가서 분석 진행 상태를 보여 준다. */
export function JobPostingForm() {
  return <RequireAuth>{() => <FormContent />}</RequireAuth>;
}

function FormContent() {
  const router = useRouter();
  const [rawText, setRawText] = useState("");
  const [jobRole, setJobRole] = useState("");
  const [years, setYears] = useState("");
  const [errors, setErrors] = useState<Errors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const next: Errors = {
      rawText: validateJobPostingText(rawText) ?? undefined,
      jobRole: validateJobRole(jobRole) ?? undefined,
      years: validateYears(years) ?? undefined,
    };
    setErrors(next);
    setFormError(null);
    if (next.rawText || next.jobRole || next.years) return;

    setPending(true);
    try {
      const accepted = await registerJobPosting({ rawText, jobRole, yearsOfExperience: years });
      router.push(`/job-postings/${accepted.id}`);
    } catch (e) {
      setFormError(toUserMessage(e));
      setPending(false);
    }
  }

  const length = countChars(rawText);
  const describe = (id: string, error?: string, hint?: string) => (error ? `${id}-error` : hint ? `${id}-hint` : undefined);

  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-1">
        <Link href="/job-postings" className="w-fit text-sm font-medium text-zinc-500 hover:text-zinc-900 dark:hover:text-zinc-100">
          공고 목록
        </Link>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h1 className="text-2xl font-bold">공고 등록</h1>
          <button
            type="button"
            onClick={() => {
              setRawText(SAMPLE_JOB_POSTING.rawText);
              setJobRole(SAMPLE_JOB_POSTING.jobRole);
              setYears(SAMPLE_JOB_POSTING.years);
              setErrors({});
            }}
            className="rounded-xl bg-white font-medium ring-1 ring-zinc-200 hover:bg-zinc-50 dark:bg-zinc-800 dark:ring-zinc-700 dark:hover:bg-zinc-700 px-3 py-1.5 text-sm"
          >
            예시 공고 채우기
          </button>
        </div>
        <p className="text-sm text-zinc-500">공고가 없으면 가상의 회사로 만든 예시 공고로 바로 시작할 수 있습니다.</p>
      </header>
      <form noValidate onSubmit={onSubmit} aria-label="공고 등록" className="card flex flex-col gap-5 p-6 sm:p-8">
        <div className="flex flex-col gap-1">
          <label htmlFor="rawText" className="text-sm font-medium">
            공고 본문
          </label>
          <textarea
            id="rawText"
            name="rawText"
            rows={12}
            value={rawText}
            onChange={(e) => setRawText(e.target.value)}
            aria-invalid={errors.rawText ? true : undefined}
            aria-describedby={describe("rawText", errors.rawText, "hint")}
            className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-4 py-3 dark:border-zinc-700 dark:bg-zinc-900"
          />
          <p className="flex justify-between gap-2 text-xs text-zinc-500">
            <span id="rawText-hint">
              {TEXT_MIN_LENGTH}자 이상 {TEXT_MAX_LENGTH.toLocaleString("ko-KR")}자 이하. 회사 소개, 담당 업무, 자격 요건을 함께 붙여 넣으면 좋습니다.
            </span>
            <span aria-live="polite">{length.toLocaleString("ko-KR")}자</span>
          </p>
          {errors.rawText && (
            <p id="rawText-error" className="text-sm text-red-600">
              {errors.rawText}
            </p>
          )}
        </div>
        <div className="flex flex-col gap-4 sm:flex-row">
          <div className="flex flex-1 flex-col gap-1">
            <label htmlFor="jobRole" className="text-sm font-medium">
              지원 직무 (선택)
            </label>
            <input
              id="jobRole"
              name="jobRole"
              value={jobRole}
              maxLength={JOB_ROLE_MAX_LENGTH * 2}
              placeholder="예: 백엔드 개발자"
              onChange={(e) => setJobRole(e.target.value)}
              aria-invalid={errors.jobRole ? true : undefined}
              aria-describedby={describe("jobRole", errors.jobRole)}
              className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-4 py-3 dark:border-zinc-700 dark:bg-zinc-900"
            />
            {errors.jobRole && (
              <p id="jobRole-error" className="text-sm text-red-600">
                {errors.jobRole}
              </p>
            )}
          </div>
          <div className="flex flex-col gap-1 sm:w-40">
            <label htmlFor="years" className="text-sm font-medium">
              연차 (선택)
            </label>
            <input
              id="years"
              name="years"
              inputMode="numeric"
              value={years}
              placeholder="예: 3"
              onChange={(e) => setYears(e.target.value)}
              aria-invalid={errors.years ? true : undefined}
              aria-describedby={describe("years", errors.years)}
              className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-4 py-3 dark:border-zinc-700 dark:bg-zinc-900"
            />
            {errors.years && (
              <p id="years-error" className="text-sm text-red-600">
                {errors.years}
              </p>
            )}
          </div>
        </div>
        {formError && (
          <p role="alert" className="rounded-xl bg-red-50 p-3 text-sm text-red-700 dark:bg-red-950 dark:text-red-300">
            {formError}
          </p>
        )}
        <button
          type="submit"
          disabled={pending}
          className="rounded-xl bg-primary hover:bg-primary-strong self-start px-4 py-2.5 font-semibold text-white disabled:opacity-60"
        >
          {pending ? "등록하는 중…" : "등록하고 역량 분석"}
        </button>
      </form>
    </main>
  );
}
