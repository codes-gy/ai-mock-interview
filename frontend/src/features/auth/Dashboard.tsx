"use client";

import { ChevronRight, FileText, MessageSquareText, UserRound } from "lucide-react";
import Link from "next/link";
import { useId } from "react";
import { GrowthPanel } from "@/features/growth/GrowthPanel";
import { RecentInterviews } from "@/features/interviews/RecentInterviews";
import { RequireAuth } from "./RequireAuth";
import { buttonClass } from "@/lib/ui";

/** 면접 준비 순서. 이름은 머리말 링크와 겹치지 않게 동작으로 쓴다 */
const STEP_ICONS = [FileText, UserRound, MessageSquareText] as const;

export const START_STEPS = [
  { href: "/job-postings/new", label: "공고 붙여 넣기", description: "지원할 채용 공고에서 요구 역량을 뽑습니다" },
  { href: "/resumes/new", label: "이력서 올리기", description: "선택 사항. 내 경험에서 질문을 만듭니다" },
  { href: "/interviews/new", label: "면접 연습하기", description: "질문과 꼬리 질문에 답하고 리포트를 받습니다" },
] as const;

/** 로그인 후 첫 화면: 내 정보, 시작 순서, 최근 면접, 점수 추이 */
export function Dashboard() {
  const idBase = useId();
  return (
    <RequireAuth>
      {(me) => (
        <main className="mx-auto flex w-full max-w-5xl flex-1 flex-col gap-6 px-5 py-10">
          {/* 이용권 잔액, 로그아웃, 화면 이동은 공통 머리말(AppHeader)에 있다 */}
          <h1 className="text-2xl font-bold">대시보드</h1>
          <section aria-label="내 정보" className={buttonClass("primary", "md", "flex flex-col gap-4 p-6 sm:flex-row sm:items-center sm:justify-between sm:p-8")}>
            <div className="flex flex-col gap-1.5">
              <p>
                <span className="text-lg font-bold">{me.email}</span>
                {me.role === "ADMIN" && <span className="ml-2 rounded-full bg-white/20 px-2 py-0.5 text-xs font-semibold">운영자</span>}
              </p>
              {me.isDemo && <p className="text-sm text-white/80">데모 계정입니다. AI 응답은 미리 정해 둔 가짜 응답을 사용합니다.</p>}
            </div>
            <Link href="/interviews/new" className="flex w-fit items-center gap-1 rounded-xl bg-white px-5 py-3 font-bold text-primary-700 hover:bg-primary-soft">
              바로 면접 보기
              <ChevronRight aria-hidden="true" className="size-4" />
            </Link>
          </section>
          <nav aria-label="시작하기" className="grid gap-4 sm:grid-cols-3">
            {START_STEPS.map((step, i) => {
              const Icon = STEP_ICONS[i];
              return (
                // 링크 이름은 제목만 두고 단계와 설명은 보조 설명으로 읽게 한다 (머리말 링크 이름과 겹치지 않게)
                <Link
                  key={step.href}
                  href={step.href}
                  aria-labelledby={`${idBase}-step-${i}`}
                  aria-describedby={`${idBase}-step-${i}-order ${idBase}-step-${i}-desc`}
                  className="card group flex flex-col gap-3 p-6 transition-shadow hover:shadow-md"
                >
                  <span className="flex items-center justify-between">
                    <span aria-hidden="true" className="grid size-11 place-items-center rounded-xl bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300">
                      <Icon className="size-5" />
                    </span>
                    <span id={`${idBase}-step-${i}-order`} className="rounded-full bg-zinc-100 px-2.5 py-1 text-xs font-semibold text-muted dark:bg-zinc-800">
                      {i + 1}단계
                    </span>
                  </span>
                  <span id={`${idBase}-step-${i}`} className="text-[1.05rem] font-bold">
                    {step.label}
                  </span>
                  <span id={`${idBase}-step-${i}-desc`} className="text-sm leading-relaxed text-muted">
                    {step.description}
                  </span>
                </Link>
              );
            })}
          </nav>
          <div className="grid gap-6 lg:grid-cols-[minmax(0,1fr)_minmax(0,1.3fr)] lg:items-start">
            <RecentInterviews />
            <GrowthPanel />
          </div>
        </main>
      )}
    </RequireAuth>
  );
}
