import type { Metadata } from "next";
import localFont from "next/font/local";
import { Suspense } from "react";
import { AppHeader, AppHeaderShell } from "@/features/layout/AppHeader";
import { THEME_INIT_SCRIPT } from "@/features/layout/theme";
import { siteUrl } from "@/lib/site";
import "./globals.css";

// Pretendard 가변 글꼴에서 자주 쓰는 글자만 남긴 변형본(약 470KB, 원본 2MB). scripts/fonts/subset_pretendard.py로 만든다.
// OFL에 따라 변형본에는 예약 이름(Pretendard)을 쓰지 않는다. 라이선스는 fonts/OFL.txt
// 남기지 않은 드문 글자는 다음 글꼴(맑은 고딕 등)로 보인다
const pretendard = localFont({
  src: "./fonts/UiSansSubset.woff2",
  weight: "45 920",
  display: "swap",
  variable: "--font-pretendard",
});

export const metadata: Metadata = {
  metadataBase: new URL(siteUrl()),
  title: "AI 모의면접",
  description: "채용 공고와 이력서로 만드는 맞춤 모의면접",
  // 이미지는 opengraph-image.png를 Next.js가 붙인다
  openGraph: {
    type: "website",
    locale: "ko_KR",
    siteName: "AI 모의면접",
    title: "AI 모의면접",
    description: "채용 공고와 이력서로 만드는 맞춤 모의면접",
  },
  twitter: { card: "summary_large_image" },
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    // 테마 스크립트가 html에 data-theme을 붙이므로 서버 결과와 달라도 경고하지 않는다
    // data-seed*: SEED 디자인 시스템의 색 모드. 실제 값(light, dark)은 head의 테마 스크립트가 첫 화면 전에 정한다
    <html
      lang="ko"
      className={`h-full antialiased ${pretendard.variable}`}
      data-seed=""
      data-seed-color-mode="system"
      data-seed-user-color-scheme="light"
      suppressHydrationWarning
    >
      <head>
        {/* 저장한 테마를 첫 화면을 그리기 전에 적용한다 (Next.js 문서 preventing-flash-before-hydration, Themes) */}
        <script dangerouslySetInnerHTML={{ __html: THEME_INIT_SCRIPT }} />
      </head>
      <body className="min-h-full flex flex-col">
        {/* 머리말은 현재 경로(usePathname)를 읽으므로 미리 렌더링할 때는 빈 머리말을 두고 브라우저에서 채운다 */}
        <Suspense fallback={<AppHeaderShell />}>
          <AppHeader />
        </Suspense>
        {children}
      </body>
    </html>
  );
}
