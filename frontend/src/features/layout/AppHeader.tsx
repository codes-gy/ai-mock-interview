"use client";

import { badgeClass } from "@/lib/ui";
import Link from "next/link";
import { usePathname } from "next/navigation";
import { MessagesSquare, Ticket } from "lucide-react";
import { useEffect, useState } from "react";
import { LogoutButton } from "@/features/auth/LogoutButton";
import { NotificationCenter } from "@/features/notifications/NotificationCenter";
import { PAGE_FRAME } from "./Page";
import { ThemeToggle } from "./ThemeToggle";
import { fetchMe, type Me } from "@/features/auth/session";
import { buttonClass } from "@/lib/ui";

/** 이미 로그인, 가입 안내가 있는 화면 (머리말에서 같은 링크를 또 보여 주지 않는다) */
const GUEST_ENTRY_PATHS = ["/", "/login", "/signup"];

type State = { kind: "loading" } | { kind: "guest" } | { kind: "user"; me: Me };

/** 로그인한 사용자가 갈 수 있는 주요 화면 */
export const NAV_LINKS = [
  { href: "/dashboard", label: "대시보드" },
  { href: "/job-postings", label: "채용 공고" },
  { href: "/resumes", label: "이력서" },
  { href: "/interviews/new", label: "면접 시작" },
  { href: "/results", label: "면접 결과" },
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

  const guestNav = state.kind === "guest" && !GUEST_ENTRY_PATHS.includes(pathname);
  return (
    <HeaderFrame toggleAlone={state.kind !== "user" && !guestNav}>
      <Link
        href={state.kind === "user" ? "/dashboard" : "/"}
        className="flex items-center gap-2 text-[1.05rem] font-bold"
      >
        <LogoMark />
        AI 모의면접
      </Link>
      {state.kind === "user" && (
        <>
          <nav
            aria-label="주요 화면"
            // 좁은 화면에서는 이름과 계정 버튼 아래 한 줄로 두고 옆으로 밀어 본다
            className="order-last -mx-2 flex w-full items-center gap-1 overflow-x-auto text-[0.95rem] whitespace-nowrap md:order-none md:mx-0 md:w-auto md:flex-1"
          >
            {NAV_LINKS.map((l) => (
              <Link
                key={l.href}
                href={l.href}
                aria-current={isCurrent(l.href) ? "page" : undefined}
                className="rounded-lg px-3 py-1.5 font-medium text-muted hover:bg-zinc-100 hover:text-zinc-900 aria-[current=page]:bg-primary-soft aria-[current=page]:font-semibold aria-[current=page]:text-primary dark:hover:bg-zinc-800 dark:aria-[current=page]:bg-primary-950 dark:aria-[current=page]:text-primary-300"
              >
                {l.label}
              </Link>
            ))}
            {state.me.role === "ADMIN" && (
              <Link
                href="/admin"
                aria-current={pathname === "/admin" ? "page" : undefined}
                className="rounded-lg px-3 py-1.5 font-medium text-muted hover:bg-zinc-100 hover:text-zinc-900 aria-[current=page]:bg-primary-soft aria-[current=page]:font-semibold aria-[current=page]:text-primary dark:hover:bg-zinc-800"
              >
                운영자
              </Link>
            )}
          </nav>
          <div className="ml-auto flex items-center gap-1.5 text-sm sm:gap-2">
            <NotificationCenter />
            {state.me.isDemo && (
              <span className={badgeClass("neutral", "rounded-full px-2.5")}>
                데모
              </span>
            )}
            <Link
              href="/credits"
              className="flex items-center gap-1.5 rounded-full bg-primary-soft px-2.5 py-1.5 font-semibold text-primary-700 hover:bg-primary-100 sm:px-3"
            >
              <Ticket aria-hidden="true" className="size-4" />
              {/* 좁은 화면에서는 아이콘과 숫자만 보인다. 화면 읽기에는 "이용권 N개"로 읽힌다 */}
              <span className="max-sm:sr-only">이용권</span> {state.me.creditBalance}개
            </Link>
            <LogoutButton />
          </div>
        </>
      )}
      {guestNav && (
        <nav aria-label="계정" className="ml-auto flex items-center gap-2 text-sm">
          <Link href="/login" className="rounded-lg px-3 py-1.5 font-medium hover:bg-zinc-100 dark:hover:bg-zinc-800">
            로그인
          </Link>
          <Link href="/signup" className={buttonClass("primary", "md")}>
            가입
          </Link>
        </nav>
      )}
    </HeaderFrame>
  );
}

function HeaderFrame({ children, toggleAlone = false }: { children: React.ReactNode; toggleAlone?: boolean }) {
  return (
    <header className="sticky top-0 z-20 border-b border-zinc-200/70 bg-white/90 backdrop-blur dark:border-zinc-800 dark:bg-zinc-950/90">
      <div className={`${PAGE_FRAME} flex flex-wrap items-center gap-x-3 gap-y-2 py-3 md:gap-x-6`}>
        {children}
        <div className={toggleAlone ? "ml-auto" : undefined}>
          <ThemeToggle />
        </div>
      </div>
    </header>
  );
}

/** 경로를 읽기 전(미리 렌더링한 화면)에 보이는 머리말. 서비스 이름만 둔다 */
export function AppHeaderShell() {
  return (
    <HeaderFrame toggleAlone>
      <span className="flex items-center gap-2 text-[1.05rem] font-bold">
        <LogoMark />
        AI 모의면접
      </span>
    </HeaderFrame>
  );
}

/** 서비스 표시. 말풍선 두 개로 면접의 질문과 답을 나타낸다 */
function LogoMark() {
  return (
    <span aria-hidden="true" className="grid size-8 place-items-center rounded-xl bg-primary text-white">
      <MessagesSquare className="size-[18px]" strokeWidth={2.2} />
    </span>
  );
}
