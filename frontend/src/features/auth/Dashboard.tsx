"use client";

import { LogoutButton } from "./LogoutButton";
import { RequireAuth } from "./RequireAuth";

/** 로그인 후 첫 화면. 면접·이용권 정보는 각 모듈 Issue에서 채운다. */
export function Dashboard() {
  return (
    <RequireAuth>
      {(me) => (
        <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-16">
          <header className="flex items-center justify-between gap-4">
            <h1 className="text-2xl font-bold">대시보드</h1>
            <LogoutButton />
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
        </main>
      )}
    </RequireAuth>
  );
}
