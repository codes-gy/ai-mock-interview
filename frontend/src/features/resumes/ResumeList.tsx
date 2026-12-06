"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { StatusBadge } from "@/features/job-postings/StatusBadge";
import { toUserMessage } from "@/lib/errors";
import { listResumes, type ResumeSummary } from "./api";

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
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-wrap items-center justify-between gap-4">
        <div className="flex flex-col gap-1">
          <Link href="/dashboard" className="text-sm text-zinc-500 underline">
            대시보드
          </Link>
          <h1 className="font-serif text-3xl font-bold tracking-tight">이력서</h1>
        </div>
        <Link
          href="/resumes/new"
          className="rounded-lg bg-zinc-900 px-4 py-2 text-sm font-semibold text-white dark:bg-zinc-100 dark:text-zinc-900"
        >
          이력서 등록
        </Link>
      </header>
      {state.kind === "loading" && <p className="text-zinc-500">이력서를 불러오고 있습니다…</p>}
      {state.kind === "error" && (
        <p role="alert" className="text-red-600">
          {state.message}
        </p>
      )}
      {state.kind === "ok" && state.items.length === 0 && (
        <section className="rounded-xl border border-dashed border-zinc-300 p-8 text-center dark:border-zinc-700">
          <p className="font-semibold">아직 등록한 이력서가 없습니다.</p>
          <p className="mt-1 text-sm text-zinc-500">이력서를 올리면 경험을 뽑아 면접 질문에 반영합니다. 연락처 같은 개인정보는 가려서 저장합니다.</p>
        </section>
      )}
      {state.kind === "ok" && state.items.length > 0 && (
        <ul aria-label="이력서 목록" className="flex flex-col divide-y divide-zinc-200 border-y border-zinc-200 dark:divide-zinc-800 dark:border-zinc-800">
          {state.items.map((item) => (
            <li key={item.id}>
              <Link
                href={`/resumes/${item.id}`}
                className="-mx-3 flex flex-col gap-2 rounded-lg px-3 py-4 hover:bg-zinc-100 dark:hover:bg-zinc-900"
              >
                <span className="font-semibold">{item.title}</span>
                <span className="flex flex-wrap items-center gap-2 text-sm text-zinc-500">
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
