"use client";

import { GuideCard, Page, PageHeader, SplitLayout } from "@/features/layout/Page";
import { buttonClass } from "@/lib/ui";
import { CircleAlert } from "lucide-react";
import { useRouter } from "next/navigation";
import { type FormEvent, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { type ProblemDetail, toUserMessage } from "@/lib/errors";
import { SAMPLE_JOB_POSTING } from "@/features/demo/samples";
import { registerJobPosting } from "./api";
import {
  countChars,
  JOB_POSTING_MESSAGES,
  JOB_ROLE_MAX_LENGTH,
  TEXT_MAX_LENGTH,
  TEXT_MIN_LENGTH,
  URL_MAX_LENGTH,
  validateJobPostingText,
  validateJobRole,
  validatePostingUrl,
  validateYears,
} from "./validation";

type Errors = { url?: string; rawText?: string; jobRole?: string; years?: string };

const INPUT_CLASS =
  "rounded-xl border border-zinc-200 bg-zinc-50 px-4 py-3 focus:border-primary focus:bg-white focus:outline-none dark:border-zinc-700 dark:bg-zinc-900 dark:focus:bg-zinc-900";

function isFetchFailure(error: unknown): error is ProblemDetail {
  return typeof error === "object" && error !== null && (error as ProblemDetail).code === "JOB_POSTING_FETCH_FAILED";
}

/**
 * 공고 등록 (/job-postings/new, ADR-017). 공고 페이지 주소만 받고 서버가 페이지를 읽어 본문을 얻는다.
 * 서버가 페이지를 읽지 못했을 때만(로그인이 필요한 페이지 등) 이유를 보여 주고 본문 붙여 넣기 칸을 연다.
 * 등록하면 상세 화면으로 가서 분석 진행 상태를 보여 준다.
 */
export function JobPostingForm() {
  return <RequireAuth>{() => <FormContent />}</RequireAuth>;
}

function FormContent() {
  const router = useRouter();
  const [url, setUrl] = useState("");
  const [rawText, setRawText] = useState("");
  const [jobRole, setJobRole] = useState("");
  const [years, setYears] = useState("");
  const [errors, setErrors] = useState<Errors>({});
  const [formError, setFormError] = useState<string | null>(null);
  /** 페이지를 읽지 못한 이유. 있으면 본문 붙여 넣기 칸을 연다 */
  const [fetchFailure, setFetchFailure] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const pasting = fetchFailure !== null;

  function changeUrl(value: string) {
    setUrl(value);
    // 주소를 고치면 새 주소를 다시 읽는다. 붙여 넣은 본문은 지우지 않고 칸만 닫는다
    if (pasting) setFetchFailure(null);
  }

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const next: Errors = {
      url: validatePostingUrl(url) ?? undefined,
      rawText: pasting ? (validateJobPostingText(rawText) ?? undefined) : undefined,
      jobRole: validateJobRole(jobRole) ?? undefined,
      years: validateYears(years) ?? undefined,
    };
    setErrors(next);
    setFormError(null);
    if (next.url || next.rawText || next.jobRole || next.years) return;

    setPending(true);
    try {
      const accepted = await registerJobPosting({ url, rawText: pasting ? rawText : null, jobRole, yearsOfExperience: years });
      router.push(`/job-postings/${accepted.id}`);
    } catch (e) {
      if (isFetchFailure(e)) setFetchFailure(e.detail ?? "");
      else setFormError(toUserMessage(e));
      setPending(false);
    }
  }

  const length = countChars(rawText);
  const describe = (id: string, error?: string, hint?: string) => (error ? `${id}-error` : hint ? `${id}-hint` : undefined);
  const submitLabel = pasting
    ? pending
      ? "등록하는 중…"
      : "붙여 넣은 본문으로 등록"
    : pending
      ? "공고를 읽는 중…"
      : "공고 읽고 역량 분석";

  return (
    <Page>
      <PageHeader
        title="공고 등록"
        back={{ href: "/job-postings", label: "공고 목록" }}
        description="공고가 없으면 가상의 회사로 만든 예시 공고 페이지로 바로 시작할 수 있습니다."
        actions={
          <button
            type="button"
            onClick={() => {
              changeUrl(`${window.location.origin}${SAMPLE_JOB_POSTING.pagePath}`);
              setJobRole(SAMPLE_JOB_POSTING.jobRole);
              setYears(SAMPLE_JOB_POSTING.years);
              setErrors({});
            }}
            className={buttonClass("secondary", "md")}
          >
            예시 공고 채우기
          </button>
        }
      />
      <SplitLayout
        asideLabel="공고 등록 안내"
        sticky
        aside={
          <GuideCard
            title="이렇게 진행됩니다"
            items={[
              { title: "공고 주소 넣기", body: "채용 사이트에서 공고 페이지 주소를 복사해 붙여 넣습니다." },
              { title: "서버가 페이지 읽기", body: "공고 페이지에서 회사 소개, 담당 업무, 자격 요건 같은 본문을 읽어 옵니다." },
              { title: "요구 역량 분석", body: "AI가 면접에서 확인할 역량 3~8개와 중요도를 뽑습니다. 보통 수십 초 걸립니다." },
            ]}
          >
            <p className="rounded-xl bg-zinc-50 p-3 text-xs leading-relaxed text-muted dark:bg-zinc-900">
              로그인해야 보이는 공고나 화면을 스크립트로 그리는 사이트는 읽지 못할 수 있습니다. 그때는 본문을 붙여 넣는 칸이 열립니다.
            </p>
          </GuideCard>
        }
      >
        <form noValidate onSubmit={onSubmit} aria-label="공고 등록" className="card flex flex-col gap-5 p-6 sm:p-8">
          <div className="flex flex-col gap-1">
            <label htmlFor="url" className="text-sm font-medium">
              공고 주소
            </label>
            <input
              id="url"
              name="url"
              type="url"
              inputMode="url"
              autoComplete="url"
              value={url}
              maxLength={URL_MAX_LENGTH * 2}
              placeholder="https://"
              onChange={(e) => changeUrl(e.target.value)}
              aria-invalid={errors.url ? true : undefined}
              aria-describedby={describe("url", errors.url, "hint")}
              className={INPUT_CLASS}
            />
            <p id="url-hint" className="text-xs text-muted">
              채용 사이트의 공고 페이지 주소를 붙여 넣으면 서버가 페이지를 읽어 본문을 가져옵니다.
            </p>
            {errors.url && (
              <p id="url-error" className="text-sm text-red-600">
                {errors.url}
              </p>
            )}
          </div>

          {pasting && (
            <div className="flex flex-col gap-3">
              <div role="alert" className="flex gap-2 rounded-xl bg-caution-soft p-3 text-sm text-caution dark:bg-zinc-800 dark:text-amber-300">
                <CircleAlert aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
                <p>
                  {fetchFailure && <span className="block">{fetchFailure}</span>}
                  <span className="block">{JOB_POSTING_MESSAGES.fetchFallback}</span>
                </p>
              </div>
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
                  className={INPUT_CLASS}
                />
                <p className="flex justify-between gap-2 text-xs text-muted">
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
            </div>
          )}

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
                className={INPUT_CLASS}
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
                className={INPUT_CLASS}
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
          <button type="submit" disabled={pending} className={buttonClass("primary", "md", "self-start")}>
            {submitLabel}
          </button>
        </form>
      </SplitLayout>
    </Page>
  );
}
