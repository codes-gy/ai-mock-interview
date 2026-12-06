"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { type FormEvent, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { toUserMessage } from "@/lib/errors";
import { SAMPLE_RESUME } from "@/features/demo/samples";
import { uploadResume } from "./api";
import { countChars, MAX_FILE_BYTES, TEXT_MAX_LENGTH, validateFile, validateText } from "./validation";

type Mode = "pdf" | "text";

/** 이력서 등록 (/resumes/new, REQ-RES-01). PDF 업로드나 텍스트 붙여 넣기 중 하나 */
export function ResumeForm() {
  return <RequireAuth>{() => <FormContent />}</RequireAuth>;
}

/** 서버의 Problem Details detail(추출 실패 안내 등)이 있으면 그대로, 없으면 코드별 공통 메시지 */
function messageOf(error: unknown): string {
  const problem = error as { code?: string; detail?: string } | undefined;
  if (problem?.code === "VALIDATION_FAILED" && problem.detail) return problem.detail;
  return toUserMessage(error);
}

function FormContent() {
  const router = useRouter();
  const [mode, setMode] = useState<Mode>("pdf");
  const [file, setFile] = useState<File | null>(null);
  const [text, setText] = useState("");
  const [title, setTitle] = useState("");
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const error = mode === "pdf" ? validateFile(file) : validateText(text);
    setFieldError(error);
    setFormError(null);
    if (error) return;

    setPending(true);
    try {
      const accepted = await uploadResume(mode === "pdf" ? { file: file!, title } : { text, title });
      router.push(`/resumes/${accepted.id}`);
    } catch (e) {
      setFormError(messageOf(e));
      setPending(false);
    }
  }

  function choose(next: Mode) {
    setMode(next);
    setFieldError(null);
  }

  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-1">
        <Link href="/resumes" className="w-fit text-sm font-medium text-zinc-500 hover:text-zinc-900 dark:hover:text-zinc-100">
          이력서 목록
        </Link>
        <div className="flex flex-wrap items-center justify-between gap-2">
          <h1 className="text-2xl font-bold">이력서 등록</h1>
          <button
            type="button"
            onClick={() => {
              choose("text");
              setText(SAMPLE_RESUME.text);
              setTitle(SAMPLE_RESUME.title);
            }}
            className="rounded-xl bg-white font-medium ring-1 ring-zinc-200 hover:bg-zinc-50 dark:bg-zinc-800 dark:ring-zinc-700 dark:hover:bg-zinc-700 px-3 py-1.5 text-sm"
          >
            예시 이력서 채우기
          </button>
        </div>
        <p className="text-sm text-zinc-500">연락처, 이메일, 주민번호, 주소, 이름 항목은 가려서 저장하고 AI에도 가린 내용만 보냅니다.</p>
      </header>
      <form noValidate onSubmit={onSubmit} aria-label="이력서 등록" className="card flex flex-col gap-5 p-6 sm:p-8">
        <div role="radiogroup" aria-label="등록 방식" className="flex gap-2">
          {(
            [
              ["pdf", "PDF 올리기"],
              ["text", "텍스트 붙여 넣기"],
            ] as const
          ).map(([value, label]) => (
            <label
              key={value}
              className="flex cursor-pointer items-center gap-2 rounded-lg border border-zinc-300 px-3 py-1.5 text-sm has-[:checked]:border-zinc-900 dark:border-zinc-700 dark:has-[:checked]:border-zinc-100"
            >
              <input type="radio" name="mode" value={value} checked={mode === value} onChange={() => choose(value)} />
              {label}
            </label>
          ))}
        </div>

        {mode === "pdf" ? (
          <div className="flex flex-col gap-1">
            <label htmlFor="resume-file" className="text-sm font-medium">
              이력서 PDF
            </label>
            <input
              id="resume-file"
              type="file"
              accept="application/pdf,.pdf"
              onChange={(e) => setFile(e.target.files?.[0] ?? null)}
              aria-invalid={fieldError ? true : undefined}
              aria-describedby={fieldError ? "resume-error" : "resume-file-hint"}
              className="text-sm"
            />
            <p id="resume-file-hint" className="text-xs text-zinc-500">
              {MAX_FILE_BYTES / 1024 / 1024}MB 이하. 이미지로 스캔한 PDF는 글자를 읽을 수 없으니 텍스트로 붙여 넣어 주세요.
            </p>
          </div>
        ) : (
          <div className="flex flex-col gap-1">
            <label htmlFor="resume-text" className="text-sm font-medium">
              이력서 텍스트
            </label>
            <textarea
              id="resume-text"
              rows={14}
              value={text}
              onChange={(e) => setText(e.target.value)}
              aria-invalid={fieldError ? true : undefined}
              aria-describedby={fieldError ? "resume-error" : "resume-text-hint"}
              className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-4 py-3 dark:border-zinc-700 dark:bg-zinc-900"
            />
            <p className="flex justify-between gap-2 text-xs text-zinc-500">
              <span id="resume-text-hint">{TEXT_MAX_LENGTH.toLocaleString("ko-KR")}자 이하</span>
              <span aria-live="polite">{countChars(text).toLocaleString("ko-KR")}자</span>
            </p>
          </div>
        )}
        {fieldError && (
          <p id="resume-error" className="text-sm text-red-600">
            {fieldError}
          </p>
        )}

        <div className="flex flex-col gap-1">
          <label htmlFor="resume-title" className="text-sm font-medium">
            제목 (선택)
          </label>
          <input
            id="resume-title"
            value={title}
            maxLength={100}
            placeholder="예: 백엔드 개발자 이력서"
            onChange={(e) => setTitle(e.target.value)}
            className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-4 py-3 dark:border-zinc-700 dark:bg-zinc-900"
          />
        </div>

        {formError && (
          <p role="alert" className="rounded-xl bg-red-50 p-3 text-sm text-red-700 dark:bg-red-950 dark:text-red-300">
            {formError}
          </p>
        )}
        <button
          type="submit"
          disabled={pending}
          className="rounded-xl bg-primary hover:bg-primary-strong self-start px-4 py-2 font-semibold text-white disabled:opacity-60"
        >
          {pending ? "올리는 중…" : "등록하고 경험 추출"}
        </button>
      </form>
    </main>
  );
}
