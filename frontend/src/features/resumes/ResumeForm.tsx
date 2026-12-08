"use client";

import { FileUp, Info } from "lucide-react";
import { useRouter } from "next/navigation";
import { type FormEvent, useRef, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { SAMPLE_RESUME } from "@/features/demo/samples";
import { GuideCard, Page, PageHeader, SplitLayout } from "@/features/layout/Page";
import { toUserMessage } from "@/lib/errors";
import { buttonClass } from "@/lib/ui";
import { uploadResume } from "./api";
import { MAX_FILE_BYTES, validateFile } from "./validation";

export const RESUME_FORM_MESSAGES = {
  demoShared: "공용 데모 계정입니다. 올린 이력서 원본은 이 계정을 쓰는 다른 사람도 볼 수 있으니 실제 개인정보가 담긴 이력서는 올리지 마세요.",
  sampleFailed: "예시 이력서를 불러오지 못했습니다. 잠시 후 다시 시도해 주세요.",
} as const;

/** 이력서 등록 (/resumes/new, REQ-RES-01). 이력서는 PDF로만 받는다(ADR-016) */
export function ResumeForm() {
  return <RequireAuth>{(me) => <FormContent isDemo={me.isDemo} />}</RequireAuth>;
}

/** 서버의 Problem Details detail(추출 실패 안내 등)이 있으면 그대로, 없으면 코드별 공통 메시지 */
function messageOf(error: unknown): string {
  const problem = error as { code?: string; detail?: string } | undefined;
  if (problem?.code === "VALIDATION_FAILED" && problem.detail) return problem.detail;
  return toUserMessage(error);
}

function FormContent({ isDemo }: { isDemo: boolean }) {
  const router = useRouter();
  const [file, setFile] = useState<File | null>(null);
  const [title, setTitle] = useState("");
  const [fieldError, setFieldError] = useState<string | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const error = validateFile(file);
    setFieldError(error);
    setFormError(null);
    if (error || !file) return;

    setPending(true);
    try {
      const accepted = await uploadResume({ file, title });
      router.push(`/resumes/${accepted.id}`);
    } catch (e) {
      setFormError(messageOf(e));
      setPending(false);
    }
  }

  /** 가상 인물의 예시 PDF를 받아 고른 파일로 넣는다. 올리기는 사용자가 누른다 */
  async function fillSample() {
    setFormError(null);
    try {
      const response = await fetch(SAMPLE_RESUME.fileUrl);
      if (!response.ok) throw new Error(`HTTP ${response.status}`);
      const blob = await response.blob();
      setFile(new File([blob], SAMPLE_RESUME.fileName, { type: "application/pdf" }));
      setTitle(SAMPLE_RESUME.title);
      setFieldError(null);
    } catch {
      setFormError(RESUME_FORM_MESSAGES.sampleFailed);
    }
  }

  return (
    <Page>
      <PageHeader
        title="이력서 등록"
        back={{ href: "/resumes", label: "이력서 목록" }}
        description="연락처, 이메일, 주민번호, 주소, 이름 항목은 가려서 저장하고 AI에도 가린 내용만 보냅니다."
        actions={
          <button type="button" onClick={() => void fillSample()} className={buttonClass("secondary", "md")}>
            예시 이력서 넣기
          </button>
        }
      />
      <SplitLayout
        asideLabel="이력서 등록 안내"
        sticky
        aside={
          <GuideCard
            title="이렇게 진행됩니다"
            items={[
              { title: "PDF 올리기", body: "글자를 고를 수 있는 PDF만 받습니다. 올린 원본은 이력서 화면에서 그대로 다시 볼 수 있습니다." },
              { title: "개인정보 가리기", body: "연락처와 이메일 같은 항목을 가린 뒤 저장하고, AI에도 가린 내용만 보냅니다." },
              { title: "경험 추출", body: "프로젝트와 성과를 뽑아 면접 질문의 40% 이상을 내 경험에서 만듭니다." },
            ]}
          >
            <p className="rounded-xl bg-zinc-50 p-3 text-xs leading-relaxed text-muted dark:bg-zinc-900">
              원본 PDF는 올린 뒤 30일이 지나면 지웁니다. 뽑아 둔 경험은 그대로 남습니다.
            </p>
          </GuideCard>
        }
      >

        {isDemo && (
          <p role="note" aria-label="공용 계정 안내" className="flex gap-2 rounded-xl bg-caution-soft p-4 text-sm leading-relaxed text-caution dark:bg-zinc-800 dark:text-amber-300">
            <Info aria-hidden="true" className="mt-0.5 size-4 shrink-0" />
            {RESUME_FORM_MESSAGES.demoShared}
          </p>
        )}

        <form noValidate onSubmit={onSubmit} aria-label="이력서 등록" className="card flex flex-col gap-5 p-6 sm:p-8">
          <div className="flex flex-col gap-2">
            <label htmlFor="resume-file" className="text-sm font-semibold text-zinc-700 dark:text-zinc-300">
              이력서 PDF
            </label>
            {/* 파일 고르기 영역. 입력 칸은 화면 밖에 두고 이 버튼이 대신 연다(입력 칸의 이름은 위 label 하나) */}
            <button
              type="button"
              onClick={() => fileInput.current?.click()}
              aria-describedby="resume-file-hint"
              className="flex cursor-pointer flex-col items-center gap-2 rounded-2xl border-2 border-dashed border-zinc-300 px-5 py-12 text-center hover:border-primary hover:bg-primary-soft/40 dark:border-zinc-700 dark:hover:bg-primary-950/40"
            >
              <span aria-hidden="true" className="grid size-12 place-items-center rounded-2xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
                <FileUp className="size-6" />
              </span>
              <span className="font-semibold">{file ? "다른 파일 고르기" : "PDF 파일 고르기"}</span>
              <span id="resume-file-hint" className="text-xs text-muted">
                {MAX_FILE_BYTES / 1024 / 1024}MB 이하. 글자를 고를 수 있는 PDF여야 합니다(이미지로 스캔한 파일은 읽을 수 없습니다).
              </span>
            </button>
            <input
              ref={fileInput}
              tabIndex={-1}
              id="resume-file"
              type="file"
              accept="application/pdf,.pdf"
              onChange={(e) => {
                setFile(e.target.files?.[0] ?? null);
                setFieldError(null);
              }}
              aria-invalid={fieldError ? true : undefined}
              aria-describedby={fieldError ? "resume-error" : "resume-file-hint"}
              className="sr-only"
            />
            {file && <p className="text-sm font-medium">고른 파일: {file.name}</p>}
            {fieldError && (
              <p id="resume-error" className="text-sm text-red-600">
                {fieldError}
              </p>
            )}
          </div>

          <div className="flex flex-col gap-1">
            <label htmlFor="resume-title" className="text-sm font-semibold text-zinc-700 dark:text-zinc-300">
              제목 (선택)
            </label>
            <input
              id="resume-title"
              value={title}
              maxLength={100}
              placeholder="예: 백엔드 개발자 이력서"
              onChange={(e) => setTitle(e.target.value)}
              className="rounded-xl border border-zinc-200 bg-zinc-50 px-4 py-3 focus:border-primary focus:bg-white focus:outline-none dark:border-zinc-700 dark:bg-zinc-900"
            />
          </div>

          {formError && (
            <p role="alert" className="rounded-xl bg-red-50 p-3 text-sm text-red-700 dark:bg-red-950 dark:text-red-300">
              {formError}
            </p>
          )}
          <button type="submit" disabled={pending} className={buttonClass("primary", "md", "self-start")}>
            {pending ? "올리는 중…" : "등록하고 경험 추출"}
          </button>
        </form>
      </SplitLayout>
    </Page>
  );
}
