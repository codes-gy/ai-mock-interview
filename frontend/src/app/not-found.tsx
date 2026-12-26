import type { Metadata } from "next";
import Link from "next/link";
import { buttonClass } from "@/lib/ui";

export const metadata: Metadata = { title: "페이지를 찾을 수 없음 | AI 모의면접" };

export default function NotFound() {
  return (
    <main className="mx-auto flex w-full max-w-xl flex-1 flex-col items-center justify-center gap-6 px-5 py-20 text-center">
      <div className="flex flex-col gap-3">
        <h1 className="text-2xl font-bold">페이지를 찾을 수 없습니다</h1>
        <p className="leading-relaxed text-muted">주소가 잘못되었거나 지워진 페이지입니다. 주소를 다시 확인해 주세요.</p>
      </div>
      <div className="flex flex-wrap justify-center gap-3">
        <Link href="/" className={buttonClass("primary")}>
          첫 화면으로
        </Link>
        <Link href="/dashboard" className={buttonClass("secondary")}>
          대시보드로
        </Link>
      </div>
    </main>
  );
}
