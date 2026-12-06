"use client";

import { ChevronRight, FileText } from "lucide-react";
import Link from "next/link";
import { useEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { toUserMessage } from "@/lib/errors";
import { type JobPostingSummary, listJobPostings } from "./api";
import { StatusBadge } from "./StatusBadge";

type State = { kind: "loading" } | { kind: "ok"; items: JobPostingSummary[] } | { kind: "error"; message: string };

/** 내 공고 목록 (/job-postings). 빈 상태, 로딩, 오류를 보여 준다. */
export function JobPostingList() {
  return <RequireAuth>{() => <ListContent />}</RequireAuth>;
}

function ListContent() {
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    listJobPostings()
      .then((items) => active && setState({ kind: "ok", items }))
      .catch((e: unknown) => active && setState({ kind: "error", message: toUserMessage(e) }));
    return () => {
      active = false;
    };
  }, []);

  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-wrap items-center justify-between gap-4">
        <h1 className="text-2xl font-bold">채용 공고</h1>
        <Link
          href="/job-postings/new"
          className="rounded-xl bg-primary hover:bg-primary-strong px-4 py-2 text-sm font-semibold text-white"
        >
          공고 등록
        </Link>
      </header>
      {state.kind === "loading" && <p className="text-zinc-500">공고를 불러오고 있습니다…</p>}
      {state.kind === "error" && (
        <p role="alert" className="text-red-600">
          {state.message}
        </p>
      )}
      {state.kind === "ok" && state.items.length === 0 && (
        <section className="card flex flex-col items-center gap-3 px-6 py-12 text-center">
          <span aria-hidden="true" className="grid size-14 place-items-center rounded-2xl bg-primary-soft text-primary dark:bg-emerald-950 dark:text-emerald-300">
            <FileText className="size-7" />
          </span>
          <p className="text-lg font-bold">아직 등록한 공고가 없습니다.</p>
          <p className="max-w-sm text-sm text-zinc-500">지원할 공고 본문을 붙여 넣으면 면접에서 확인할 역량을 뽑아 드립니다.</p>
        </section>
      )}
      {state.kind === "ok" && state.items.length > 0 && (
        <ul aria-label="공고 목록" className="flex flex-col gap-3">
          {state.items.map((item) => (
            <li key={item.id}>
              <Link
                href={`/job-postings/${item.id}`}
                className="card flex items-center gap-4 p-5 transition-shadow hover:shadow-md"
              >
                <span aria-hidden="true" className="grid size-11 shrink-0 place-items-center rounded-xl bg-primary-soft text-primary dark:bg-emerald-950 dark:text-emerald-300">
                  <FileText className="size-5" />
                </span>
                <span className="flex min-w-0 flex-1 flex-col gap-2">
                <span className="truncate font-semibold">{item.excerpt}</span>
                <span className="flex flex-wrap items-center gap-2 text-sm text-zinc-500">
                  <StatusBadge status={item.analysisStatus} />
                  {item.jobRole && <span>{item.jobRole}</span>}
                  {item.yearsOfExperience != null && <span>{item.yearsOfExperience}년차</span>}
                  {item.analysisStatus === "DONE" && <span>역량 {item.competencyCount}개</span>}
                </span>
                </span>
                <ChevronRight aria-hidden="true" className="size-5 shrink-0 text-zinc-400" />
              </Link>
            </li>
          ))}
        </ul>
      )}
    </main>
  );
}
