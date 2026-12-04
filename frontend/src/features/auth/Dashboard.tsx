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
        <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-16">
          {/* 이용권 잔액, 로그아웃, 화면 이동은 공통 머리말(AppHeader)에 있다 */}
          <h1 className="text-2xl font-bold">대시보드</h1>
          <section aria-label="내 정보" className="rounded-xl border border-zinc-200 p-4 dark:border-zinc-800">
            <p>
              <span className="font-semibold">{me.email}</span>
              {me.role === "ADMIN" && <span className="ml-2 text-sm text-zinc-500">운영자</span>}
            </p>
            {me.isDemo && (
              <p className="mt-2 text-sm text-emerald-700 dark:text-emerald-400">
                데모 계정입니다. AI 응답은 미리 정해 둔 가짜 응답을 사용합니다.
              </p>
            )}
          </section>
          <nav aria-label="시작하기" className="grid gap-3 sm:grid-cols-3">
            {START_STEPS.map((step, i) => (
              // 링크 이름은 제목만 두고 단계와 설명은 보조 설명으로 읽게 한다 (머리말 링크 이름과 겹치지 않게)
              <Link
                key={step.href}
                href={step.href}
                aria-labelledby={`${idBase}-step-${i}`}
                aria-describedby={`${idBase}-step-${i}-order ${idBase}-step-${i}-desc`}
                className="flex flex-col gap-1 rounded-xl border border-zinc-200 p-4 hover:border-zinc-400 dark:border-zinc-800 dark:hover:border-zinc-600"
              >
                <span id={`${idBase}-step-${i}-order`} className="text-xs text-zinc-500">
                  {i + 1}단계
                </span>
                <span id={`${idBase}-step-${i}`} className="font-semibold">
                  {step.label}
                </span>
                <span id={`${idBase}-step-${i}-desc`} className="text-sm text-zinc-500">
                  {step.description}
                </span>
              </Link>
            ))}
          </nav>
          <RecentInterviews />
          <GrowthPanel />
        </main>
      )}
    </RequireAuth>
  );
}
