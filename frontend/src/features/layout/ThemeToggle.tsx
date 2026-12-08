"use client";

import { Moon, Sun } from "lucide-react";
import { useLayoutEffect, useSyncExternalStore } from "react";
import { applyTheme, currentTheme, readStoredTheme, subscribeTheme, type Theme } from "./theme";

/**
 * 라이트와 다크를 바꾸는 머리말 버튼. 처음에는 저장한 값, 없으면 운영체제 설정을 따른다.
 * 서버는 사용자의 테마를 모르므로, 브라우저에서 값을 읽기 전에는 자리만 차지하는 버튼을 둔다.
 */
export function ThemeToggle() {
  // 서버에서는 테마를 모르므로 null, 브라우저에서는 html 속성과 운영체제 설정을 구독한다
  const theme = useSyncExternalStore<Theme | null>(subscribeTheme, currentTheme, () => null);

  // 개발 모드의 다시 마운트가 html 속성을 지워도 저장한 값을 그리기 전에 다시 붙인다
  useLayoutEffect(() => {
    const stored = readStoredTheme();
    if (stored && document.documentElement.getAttribute("data-theme") !== stored) applyTheme(stored, false);
  }, []);

  if (theme === null) {
    return <span aria-hidden="true" className="size-8 shrink-0 sm:size-9" />;
  }
  const next: Theme = theme === "dark" ? "light" : "dark";
  return (
    <button
      type="button"
      onClick={() => applyTheme(next)}
      aria-label={next === "dark" ? "다크 모드로 전환" : "라이트 모드로 전환"}
      title={next === "dark" ? "다크 모드로 전환" : "라이트 모드로 전환"}
      className="grid size-8 shrink-0 place-items-center rounded-xl sm:size-9 text-zinc-600 hover:bg-zinc-100 hover:text-zinc-900 dark:text-zinc-300 dark:hover:bg-zinc-800 dark:hover:text-zinc-100"
    >
      {theme === "dark" ? <Sun aria-hidden="true" className="size-[18px]" /> : <Moon aria-hidden="true" className="size-[18px]" />}
    </button>
  );
}
