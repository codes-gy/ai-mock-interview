import type { Metadata } from "next";
import { IBM_Plex_Sans_KR, Noto_Serif_KR } from "next/font/google";
import { Suspense } from "react";
import { AppHeader, AppHeaderShell } from "@/features/layout/AppHeader";
import "./globals.css";

// 한글 글꼴은 미리 불러올 하위 집합(subsets)이 없어 preload를 끈다. 글자 범위별 파일은 next/font가 자체 호스팅한다
const plex = IBM_Plex_Sans_KR({ weight: ["400", "500", "600", "700"], preload: false, display: "swap", variable: "--font-plex" });
const myeongjo = Noto_Serif_KR({ weight: ["500", "700"], preload: false, display: "swap", variable: "--font-myeongjo" });

export const metadata: Metadata = {
  title: "AI 모의면접",
  description: "채용 공고와 이력서로 만드는 맞춤 모의면접",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="ko" className={`h-full antialiased ${plex.variable} ${myeongjo.variable}`}>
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
