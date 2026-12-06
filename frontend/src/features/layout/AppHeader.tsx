"use client";

import Link from "next/link";
import { usePathname } from "next/navigation";
import { useEffect, useState } from "react";
import { LogoutButton } from "@/features/auth/LogoutButton";
import { fetchMe, type Me } from "@/features/auth/session";

/** 이미 로그인, 가입 안내가 있는 화면 (머리말에서 같은 링크를 또 보여 주지 않는다) */
const GUEST_ENTRY_PATHS = ["/", "/login", "/signup"];

type State = { kind: "loading" } | { kind: "guest" } | { kind: "user"; me: Me };

/** 로그인한 사용자가 갈 수 있는 주요 화면 */
export const NAV_LINKS = [
  { href: "/dashboard", label: "대시보드" },
  { href: "/job-postings", label: "채용 공고" },
  { href: "/resumes", label: "이력서" },
  { href: "/interviews/new", label: "면접 시작" },
  { href: "/settings", label: "설정" },
] as const;

/**
 * 모든 화면 위의 공통 머리말: 서비스 이름, 주요 화면 링크, 이용권 잔액, 로그아웃.
 * 화면을 옮길 때마다 내 정보를 다시 읽어 이용권 잔액과 로그인 상태를 맞춘다(면접을 시작하면 잔액이 줄어든다).
 * 링크는 내 정보를 받은 뒤 브라우저에서만 그리므로 서버 렌더링 결과와 어긋나지 않는다.
 */
export function AppHeader() {
  const pathname = usePathname();
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    fetchMe()
      .then(
        (me) =>
          active && setState(me ? { kind: "user", me } : { kind: "guest" }),
      )
      .catch(() => active && setState({ kind: "guest" }));
    return () => {
      active = false;
    };
  }, [pathname]);

  // 목록 화면은 그 아래 상세 화면에서도 현재 위치로 표시한다 (예: /job-postings/3)
  const isCurrent = (href: string) =>
    pathname === href ||
    (href !== "/interviews/new" && pathname.startsWith(`${href}/`));

  return (
    <HeaderFrame>
      <Link
        href={state.kind === "user" ? "/dashboard" : "/"}
        className="font-serif text-lg font-bold tracking-tight"
      >
        AI 모의면접
      </Link>
      {state.kind === "user" && (
        <>
          <nav
            aria-label="주요 화면"
            // 좁은 화면에서는 이름과 계정 버튼 아래 한 줄로 두고 옆으로 밀어 본다
            className="order-last -mx-1 flex w-full items-center gap-x-4 overflow-x-auto text-sm whitespace-nowrap md:order-none md:mx-0 md:w-auto md:flex-1"
          >
            {NAV_LINKS.map((l) => (
              <Link
                key={l.href}
                href={l.href}
                aria-current={isCurrent(l.href) ? "page" : undefined}
                className="rounded px-1 py-0.5 hover:underline aria-[current=page]:font-semibold aria-[current=page]:underline"
              >
                {l.label}
              </Link>
            ))}
            {state.me.role === "ADMIN" && (
              <Link
                href="/admin"
                aria-current={pathname === "/admin" ? "page" : undefined}
                className="rounded px-1 py-0.5 hover:underline aria-[current=page]:font-semibold"
              >
                운영자
              </Link>
            )}
          </nav>
          <div className="ml-auto flex items-center gap-2 text-sm">
            {state.me.isDemo && (
              <span className="rounded bg-emerald-50 px-2 py-0.5 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-200">
                데모
              </span>
            )}
            <Link
              href="/credits"
              className="rounded-lg bg-zinc-100 px-2.5 py-1 font-medium hover:bg-zinc-200 dark:bg-zinc-900 dark:hover:bg-zinc-800"
            >
              이용권 {state.me.creditBalance}개
            </Link>
            <LogoutButton />
          </div>
        </>
      )}
      {state.kind === "guest" && !GUEST_ENTRY_PATHS.includes(pathname) && (
        <nav aria-label="계정" className="ml-auto flex gap-3 text-sm">
          <Link href="/login" className="hover:underline">
            로그인
          </Link>
          <Link href="/signup" className="hover:underline">
            가입
          </Link>
        </nav>
      )}
    </HeaderFrame>
  );
}

function HeaderFrame({ children }: { children: React.ReactNode }) {
  return (
    <header className="border-b border-zinc-200 bg-paper dark:border-zinc-800">
      <div className="mx-auto flex w-full max-w-5xl flex-wrap items-center gap-x-4 gap-y-2 px-4 py-3">
        {children}
      </div>
    </header>
  );
}

/** 경로를 읽기 전(미리 렌더링한 화면)에 보이는 머리말. 서비스 이름만 둔다 */
export function AppHeaderShell() {
  return (
    <HeaderFrame>
      <span className="font-serif text-lg font-bold tracking-tight">AI 모의면접</span>
    </HeaderFrame>
  );
}
