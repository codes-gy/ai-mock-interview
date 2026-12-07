"use client";

import { Callout as SeedCallout } from "@seed-design/react";
import type { ComponentProps, ReactNode } from "react";

/**
 * 화면 안의 안내 상자(SEED Callout). 색은 뜻으로 고른다(frontend/DESIGN.md).
 * - info: 진행 중, 도움말 (파랑)
 * - warning: 주의가 필요함, 개인정보 노출 경고 (노랑)
 * - critical: 실패, 오류 (빨강)
 * - positive: 끝남, 성공 (초록)
 * 버튼이나 링크를 함께 둘 수 있게 설명 칸을 div로 그린다. role, aria-label 같은 속성은 바깥 상자에 붙는다.
 */
const TONE = { info: "informative", warning: "warning", critical: "critical", positive: "positive", neutral: "neutral" } as const;

type NoticeProps = Omit<ComponentProps<typeof SeedCallout.Root>, "tone" | "title" | "children"> & {
  tone?: keyof typeof TONE;
  title?: ReactNode;
  children: ReactNode;
};

export function Notice({ tone = "info", title, children, ...rest }: NoticeProps) {
  return (
    <SeedCallout.Root tone={TONE[tone]} {...rest}>
      <SeedCallout.Content>
        {title && <SeedCallout.Title>{title}</SeedCallout.Title>}
        <SeedCallout.Description asChild>
          <div className="flex flex-col items-start gap-2">{children}</div>
        </SeedCallout.Description>
      </SeedCallout.Content>
    </SeedCallout.Root>
  );
}
