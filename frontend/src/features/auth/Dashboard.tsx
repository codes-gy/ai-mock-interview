"use client";

import Link from "next/link";
import { useId } from "react";
import { GrowthPanel } from "@/features/growth/GrowthPanel";
import { RecentInterviews } from "@/features/interviews/RecentInterviews";
import { RequireAuth } from "./RequireAuth";

/** 면접 준비 순서. 이름은 머리말 링크와 겹치지 않게 동작으로 쓴다 */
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
        <main className="mx-auto grid w-full max-w-6xl flex-1 gap-12 px-5 py-12 sm:px-8 lg:grid-cols-[minmax(0,20rem)_minmax(0,1fr)] lg:gap-16">
          {/* 이용권 잔액, 로그아웃, 화면 이동은 공통 머리말(AppHeader)에 있다 */}
          <div className="flex flex-col gap-10">
            <header className="flex flex-col gap-3">
              <h1 className="font-serif text-3xl font-bold tracking-tight">대시보드</h1>
              <section aria-label="내 정보" className="text-sm">
                <p>
                  <span className="font-semibold">{me.email}</span>
                  {me.role === "ADMIN" && <span className="ml-2 text-zinc-500">운영자</span>}
                </p>
                {me.isDemo && <p className="mt-1 text-emerald-700 dark:text-emerald-400">데모 계정입니다. AI 응답은 미리 정해 둔 가짜 응답을 사용합니다.</p>}
              </section>
            </header>
            {/* 실제로 순서가 있는 준비 과정이라 번호를 크게 둔다 */}
            <nav aria-label="시작하기" className="flex flex-col">
              {START_STEPS.map((step, i) => (
                // 링크 이름은 제목만 두고 단계와 설명은 보조 설명으로 읽게 한다 (머리말 링크 이름과 겹치지 않게)
                <Link
                  key={step.href}
                  href={step.href}
                  aria-labelledby={`${idBase}-step-${i}`}
                  aria-describedby={`${idBase}-step-${i}-order ${idBase}-step-${i}-desc`}
                  className="group grid grid-cols-[3rem_1fr] gap-x-3 border-t border-zinc-300 py-5 last:border-b dark:border-zinc-700"
                >
                  <span aria-hidden="true" className="row-span-2 font-serif text-4xl leading-none font-bold text-zinc-300 group-hover:text-navy dark:text-zinc-700">
                    {i + 1}
                  </span>
                  <span id={`${idBase}-step-${i}-order`} className="sr-only">
                    {i + 1}단계
                  </span>
                  <span id={`${idBase}-step-${i}`} className="font-semibold group-hover:underline group-hover:underline-offset-4">
                    {step.label}
                  </span>
                  <span id={`${idBase}-step-${i}-desc`} className="text-sm text-zinc-500">
                    {step.description}
                  </span>
                </Link>
              ))}
            </nav>
          </div>
          <div className="flex flex-col gap-12">
            <RecentInterviews />
            <GrowthPanel />
          </div>
        </main>
      )}
    </RequireAuth>
  );
}
