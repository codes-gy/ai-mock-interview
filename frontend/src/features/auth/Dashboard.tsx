"use client";

import Link from "next/link";
import { GrowthPanel } from "@/features/growth/GrowthPanel";
import { LogoutButton } from "./LogoutButton";
import { RequireAuth } from "./RequireAuth";

/** 로그인 후 첫 화면. 면접 정보는 면접 Issue에서 채운다. */
export function Dashboard() {
  return (
    <RequireAuth>
      {(me) => (
        <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-16">
          <header className="flex items-center justify-between gap-4">
            <h1 className="text-2xl font-bold">대시보드</h1>
            <div className="flex items-center gap-3">
              <Link
                href="/credits"
                className="rounded-lg bg-zinc-100 px-3 py-1.5 text-sm font-medium hover:bg-zinc-200 dark:bg-zinc-900 dark:hover:bg-zinc-800"
              >
                이용권 {me.creditBalance}개
              </Link>
              <LogoutButton />
            </div>
          </header>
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
          <nav aria-label="바로 가기" className="flex gap-3 text-sm">
            <Link href="/job-postings" className="font-semibold underline">
              채용 공고
            </Link>
            <Link href="/resumes" className="font-semibold underline">
              이력서
            </Link>
            <Link href="/settings" className="font-semibold underline">
              설정
            </Link>
            <Link href="/interviews/new" className="font-semibold underline">
              면접 시작
            </Link>
          </nav>
          <GrowthPanel />
        </main>
      )}
    </RequireAuth>
  );
}
