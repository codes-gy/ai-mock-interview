import { actionButton } from "@seed-design/css/recipes/action-button";
import { badge } from "@seed-design/css/recipes/badge";

/**
 * 화면 공통 스타일. 버튼과 배지는 SEED 디자인 시스템의 부품 모양(레시피)을 그대로 쓴다(frontend/DESIGN.md).
 * 링크(Link)에도 버튼 모양을 입힐 수 있게 클래스 이름으로 준다. 카드는 globals.css의 `.card` 클래스를 쓴다.
 */

/** 거짓 값을 빼고 클래스 이름을 이어 붙인다 */
export function cx(...names: Array<string | false | null | undefined>): string {
  return names.filter(Boolean).join(" ");
}

type ButtonVariant = "primary" | "primaryOutline" | "secondary" | "danger" | "dangerOutline";
type ButtonSize = "xs" | "sm" | "md" | "lg";

/**
 * 우리 이름과 SEED 변형의 대응. SEED 안내대로 brandSolid(파랑)는 한 화면의 주요 동작 하나에만 쓴다.
 * dangerOutline은 SEED에 없어서 테두리 버튼에 위험 글자색만 더한다
 */
const BUTTON_VARIANT = {
  primary: { variant: "brandSolid" },
  primaryOutline: { variant: "brandOutline" },
  secondary: { variant: "neutralWeak" },
  danger: { variant: "criticalSolid" },
  // SEED 부품 CSS는 층 밖에 있어 Tailwind 유틸리티보다 앞서므로 글자색은 !로 덮는다(frontend/DESIGN.md)
  dangerOutline: { variant: "neutralOutline", extra: "text-danger!" },
} as const satisfies Record<ButtonVariant, { variant: string; extra?: string }>;

const BUTTON_SIZE = { xs: "xsmall", sm: "small", md: "medium", lg: "large" } as const satisfies Record<ButtonSize, string>;

/**
 * 버튼 모양 클래스(SEED ActionButton). [extra]에는 배치(self-start, flex-1, 너비)만 넣는다.
 * 여백, 색, 글자 크기는 SEED 부품 CSS가 정하고 Tailwind 유틸리티로는 바뀌지 않는다
 */
export function buttonClass(variant: ButtonVariant, size: ButtonSize = "md", extra?: string): string {
  const v: { variant: (typeof BUTTON_VARIANT)[ButtonVariant]["variant"]; extra?: string } = BUTTON_VARIANT[variant];
  return cx(actionButton({ variant: v.variant, size: BUTTON_SIZE[size] }), v.extra, extra);
}

type BadgeTone = "neutral" | "primary" | "good" | "caution" | "danger" | "info";

const BADGE_TONE = {
  neutral: "neutral",
  primary: "brand",
  good: "positive",
  caution: "warning",
  danger: "critical",
  info: "informative",
} as const satisfies Record<BadgeTone, string>;

/** 작은 상태 표시(SEED Badge, 연한 바탕). 색은 뜻에 맞춰 고른다(노랑은 경고에만) */
export function badgeClass(tone: BadgeTone, extra?: string): string {
  const slots = badge({ tone: BADGE_TONE[tone], variant: "weak", size: "medium" });
  return cx(slots.root, slots.label, extra);
}
