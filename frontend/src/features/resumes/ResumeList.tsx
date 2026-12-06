"use client";

import { BackLink } from "@/features/layout/BackLink";
import { UserRound } from "lucide-react";
import Link from "next/link";
import { useEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { StatusBadge } from "@/features/job-postings/StatusBadge";
import { toUserMessage } from "@/lib/errors";
import { listResumes, type ResumeSummary } from "./api";
import { buttonClass } from "@/lib/ui";

type State = { kind: "loading" } | { kind: "ok"; items: ResumeSummary[] } | { kind: "error"; message: string };

const SOURCE_LABEL: Record<ResumeSummary["sourceType"], string> = { PDF: "PDF", TEXT: "텍스트" };

/** 내 이력서 목록 (/resumes, REQ-RES-01) */
export function ResumeList() {
  return <RequireAuth>{() => <ListContent />}</RequireAuth>;
}

function ListContent() {
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    listResumes()
      .then((items) => active && setState({ kind: "ok", items }))
      .catch((e: unknown) => active && setState({ kind: "error", message: toUserMessage(e) }));
    return () => {
      active = false;
    };
  }, []);

  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-5 py-10">
      <header className="flex flex-wrap items-center justify-between gap-4">
        <div className="flex flex-col gap-1">
          <BackLink href="/dashboard">대시보드</BackLink>
          <h1 className="text-2xl font-bold">이력서</h1>
        </div>
        <Link
          href="/resumes/new"
          className={buttonClass("primary", "sm")}
        >
          이력서 등록
        </Link>
      </header>
      {state.kind === "loading" && <p className="text-muted">이력서를 불러오고 있습니다…</p>}
      {state.kind === "error" && (
        <p role="alert" className="text-red-600">
          {state.message}
        </p>
      )}
      {state.kind === "ok" && state.items.length === 0 && (
        <section className="card flex flex-col items-center gap-3 px-6 py-12 text-center">
          <span aria-hidden="true" className="grid size-14 place-items-center rounded-2xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
            <UserRound className="size-7" />
          </span>
          <p className="text-lg font-bold">아직 등록한 이력서가 없습니다.</p>
          <p className="max-w-sm text-sm text-muted">이력서를 올리면 경험을 뽑아 면접 질문에 반영합니다. 연락처 같은 개인정보는 가려서 저장합니다.</p>
        </section>
      )}
      {state.kind === "ok" && state.items.length > 0 && (
        <ul aria-label="이력서 목록" className="flex flex-col gap-3">
          {state.items.map((item) => (
            <li key={item.id}>
              <Link
                href={`/resumes/${item.id}`}
                className="card flex flex-col gap-2 p-5 transition-shadow hover:shadow-md"
              >
                <span className="font-semibold">{item.title}</span>
                <span className="flex flex-wrap items-center gap-2 text-sm text-muted">
                  <StatusBadge status={item.analysisStatus} />
                  <span>{SOURCE_LABEL[item.sourceType]}</span>
                  {item.analysisStatus === "DONE" && <span>경험 {item.experienceCount}개</span>}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </main>
  );
}
