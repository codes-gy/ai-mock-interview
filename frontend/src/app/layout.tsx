import type { Metadata } from "next";
import localFont from "next/font/local";
import { Suspense } from "react";
import { AppHeader, AppHeaderShell } from "@/features/layout/AppHeader";
import "./globals.css";

// Pretendard 가변 글꼴. 패키지에 든 파일을 자체 호스팅하므로 빌드할 때 외부 네트워크가 필요 없다
const pretendard = localFont({
  src: "../../node_modules/pretendard/dist/web/variable/woff2/PretendardVariable.woff2",
  weight: "45 920",
  display: "swap",
  variable: "--font-pretendard",
});

export const metadata: Metadata = {
  title: "AI 모의면접",
  description: "채용 공고와 이력서로 만드는 맞춤 모의면접",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="ko" className={`h-full antialiased ${pretendard.variable}`}>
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
