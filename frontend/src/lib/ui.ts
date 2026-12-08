/**
 * 화면 공통 스타일. 버튼과 배지의 모양을 한 곳에서 정한다.
 * 카드는 globals.css의 `.card` 클래스를 쓴다.
 */

/** 거짓 값을 빼고 클래스 이름을 이어 붙인다 */
export function cx(...names: Array<string | false | null | undefined>): string {
  return names.filter(Boolean).join(" ");
}

type ButtonVariant = "primary" | "secondary" | "danger" | "dangerOutline";
type ButtonSize = "sm" | "md" | "lg";

const BUTTON_BASE =
  "inline-flex items-center justify-center gap-1.5 rounded-xl transition-colors disabled:cursor-not-allowed disabled:opacity-60";

const BUTTON_VARIANT: Record<ButtonVariant, string> = {
  primary: "bg-primary font-bold text-white hover:bg-primary-strong",
  secondary: "bg-surface font-semibold ring-1 ring-line hover:bg-zinc-50 dark:hover:bg-zinc-800",
  danger: "bg-red-700 font-semibold text-white hover:bg-red-800",
  dangerOutline: "bg-surface font-semibold text-red-700 ring-1 ring-red-200 hover:bg-red-50 dark:text-red-300 dark:ring-red-900 dark:hover:bg-red-950",
};

const BUTTON_SIZE: Record<ButtonSize, string> = {
  sm: "px-3 py-2 text-sm",
  md: "px-5 py-3",
  lg: "px-6 py-4 text-[1.05rem]",
};

/** 버튼 모양 클래스. [extra]에는 배치(self-start, flex-1 등)만 넣는다 */
export function buttonClass(variant: ButtonVariant, size: ButtonSize = "md", extra?: string): string {
  return cx(BUTTON_BASE, BUTTON_VARIANT[variant], BUTTON_SIZE[size], extra);
}

type BadgeTone = "neutral" | "primary" | "good" | "caution" | "danger";

const BADGE_TONE: Record<BadgeTone, string> = {
  neutral: "bg-zinc-100 text-zinc-700 dark:bg-zinc-800 dark:text-zinc-300",
  primary: "bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300",
  good: "bg-good-soft text-good dark:bg-zinc-800 dark:text-emerald-300",
  caution: "bg-caution-soft text-caution dark:bg-zinc-800 dark:text-amber-300",
  danger: "bg-red-50 text-red-700 dark:bg-red-950 dark:text-red-300",
};

/** 작은 상태 표시. 색은 뜻에 맞춰 고른다(주황은 경고에만) */
export function badgeClass(tone: BadgeTone, extra?: string): string {
  return cx("inline-flex w-fit items-center rounded-md px-2 py-1 text-xs font-semibold", BADGE_TONE[tone], extra);
}
