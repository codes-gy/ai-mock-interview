"use client";

import { Page, PageHeader } from "@/features/layout/Page";
import { ChevronRight, Plus, UserRound } from "lucide-react";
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
    <Page>
      <PageHeader
        title="이력서"
        back={{ href: "/dashboard", label: "대시보드" }}
        description="이력서 PDF를 올리면 경험을 뽑아 면접 질문에 반영합니다. 연락처 같은 개인정보는 가려서 저장합니다."
        actions={
          <Link href="/resumes/new" className={buttonClass("primary", "md")}>
            <Plus aria-hidden="true" className="size-4" />
            이력서 등록
          </Link>
        }
      />
      {state.kind === "loading" && <p className="text-muted">이력서를 불러오고 있습니다…</p>}
      {state.kind === "error" && (
        <p role="alert" className="text-red-600">
          {state.message}
        </p>
      )}
      {state.kind === "ok" && state.items.length === 0 && (
        <section className="card flex flex-col items-center gap-3 px-6 py-16 text-center">
          <span aria-hidden="true" className="grid size-14 place-items-center rounded-2xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
            <UserRound className="size-7" />
          </span>
          <p className="text-lg font-bold">아직 등록한 이력서가 없습니다.</p>
          <p className="max-w-sm text-sm text-muted">이력서를 올리면 경험을 뽑아 면접 질문에 반영합니다. 연락처 같은 개인정보는 가려서 저장합니다.</p>
        </section>
      )}
      {state.kind === "ok" && state.items.length > 0 && (
        <ul aria-label="이력서 목록" className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4">
          {state.items.map((item) => (
            <li key={item.id} className="flex">
              <Link
                href={`/resumes/${item.id}`}
                className="card group flex w-full flex-col gap-4 p-5 transition-shadow hover:shadow-md"
              >
                <span className="flex items-center justify-between gap-2">
                  <span aria-hidden="true" className="grid size-10 shrink-0 place-items-center rounded-xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
                    <UserRound className="size-5" />
                  </span>
                  <StatusBadge status={item.analysisStatus} />
                </span>
                <span className="line-clamp-2 font-semibold leading-6">{item.title}</span>
                <span className="mt-auto flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-line pt-3 text-sm text-muted">
                  <span>{SOURCE_LABEL[item.sourceType]}</span>
                  {item.analysisStatus === "DONE" && <span>경험 {item.experienceCount}개</span>}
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
