import type { Metadata } from "next";
import "./globals.css";

export const metadata: Metadata = {
  title: "AI 모의면접",
  description: "채용 공고와 이력서로 만드는 맞춤 모의면접",
};

export default function RootLayout({ children }: LayoutProps<"/">) {
  return (
    <html lang="ko" className="h-full antialiased">
      <body className="min-h-full flex flex-col">{children}</body>
    </html>
  );
}
