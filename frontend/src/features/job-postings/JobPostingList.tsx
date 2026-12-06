"use client";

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
        <h1 className="font-serif text-3xl font-bold tracking-tight">채용 공고</h1>
        <Link
          href="/job-postings/new"
          className="rounded-lg bg-zinc-900 px-4 py-2 text-sm font-semibold text-white dark:bg-zinc-100 dark:text-zinc-900"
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
        <section className="rounded-xl border border-dashed border-zinc-300 p-8 text-center dark:border-zinc-700">
          <p className="font-semibold">아직 등록한 공고가 없습니다.</p>
          <p className="mt-1 text-sm text-zinc-500">지원할 공고 본문을 붙여 넣으면 면접에서 확인할 역량을 뽑아 드립니다.</p>
        </section>
      )}
      {state.kind === "ok" && state.items.length > 0 && (
        <ul aria-label="공고 목록" className="flex flex-col divide-y divide-zinc-200 border-y border-zinc-200 dark:divide-zinc-800 dark:border-zinc-800">
          {state.items.map((item) => (
            <li key={item.id}>
              <Link
                href={`/job-postings/${item.id}`}
                className="-mx-3 flex flex-col gap-2 rounded-lg px-3 py-4 hover:bg-zinc-100 dark:hover:bg-zinc-900"
              >
                <span className="font-semibold">{item.excerpt}</span>
                <span className="flex flex-wrap items-center gap-2 text-sm text-zinc-500">
                  <StatusBadge status={item.analysisStatus} />
                  {item.jobRole && <span>{item.jobRole}</span>}
                  {item.yearsOfExperience != null && <span>{item.yearsOfExperience}년차</span>}
                  {item.analysisStatus === "DONE" && <span>역량 {item.competencyCount}개</span>}
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </main>
  );
}
