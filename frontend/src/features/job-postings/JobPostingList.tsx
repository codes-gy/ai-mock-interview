"use client";

import { ChevronRight, FileText, Plus } from "lucide-react";
import { Page, PageHeader } from "@/features/layout/Page";
import Link from "next/link";
import { useEffect, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { toUserMessage } from "@/lib/errors";
import { type JobPostingSummary, listJobPostings } from "./api";
import { StatusBadge } from "./StatusBadge";
import { buttonClass } from "@/lib/ui";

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
    <Page>
      <PageHeader
        title="채용 공고"
        description="지원할 공고의 주소를 넣으면 면접에서 확인할 역량과 중요도를 뽑습니다."
        actions={
          <Link href="/job-postings/new" className={buttonClass("primary", "md")}>
            <Plus aria-hidden="true" className="size-4" />
            공고 등록
          </Link>
        }
      />
      {state.kind === "loading" && <p className="text-muted">공고를 불러오고 있습니다…</p>}
      {state.kind === "error" && (
        <p role="alert" className="text-red-600">
          {state.message}
        </p>
      )}
      {state.kind === "ok" && state.items.length === 0 && (
        <section className="card flex flex-col items-center gap-3 px-6 py-16 text-center">
          <span aria-hidden="true" className="grid size-14 place-items-center rounded-2xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
            <FileText className="size-7" />
          </span>
          <p className="text-lg font-bold">아직 등록한 공고가 없습니다.</p>
          <p className="max-w-sm text-sm text-muted">지원할 공고의 주소를 넣으면 면접에서 확인할 역량을 뽑아 드립니다.</p>
        </section>
      )}
      {state.kind === "ok" && state.items.length > 0 && (
        <ul aria-label="공고 목록" className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4">
          {state.items.map((item) => (
            <li key={item.id} className="flex">
              <Link
                href={`/job-postings/${item.id}`}
                className="card group flex w-full flex-col gap-4 p-5 transition-shadow hover:shadow-md"
              >
                <span className="flex items-center justify-between gap-2">
                  <span aria-hidden="true" className="grid size-10 shrink-0 place-items-center rounded-xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
                    <FileText className="size-5" />
                  </span>
                  <StatusBadge status={item.analysisStatus} />
                </span>
                <span className="line-clamp-2 min-h-[3rem] font-semibold leading-6">{item.excerpt}</span>
                <span className="mt-auto flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-line pt-3 text-sm text-muted">
                  {item.jobRole && <span>{item.jobRole}</span>}
                  {item.yearsOfExperience != null && <span>{item.yearsOfExperience}년차</span>}
                  {item.analysisStatus === "DONE" && <span>역량 {item.competencyCount}개</span>}
                  <span className="ml-auto flex items-center gap-1 text-xs">
                    {new Date(item.createdAt).toLocaleDateString("ko-KR", { timeZone: "Asia/Seoul" })}
                    <ChevronRight aria-hidden="true" className="size-4 text-zinc-400 transition-transform group-hover:translate-x-0.5" />
                  </span>
                </span>
              </Link>
            </li>
          ))}
        </ul>
      )}
    </Page>
  );
}
