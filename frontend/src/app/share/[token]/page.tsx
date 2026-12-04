import type { Metadata } from "next";
import { Suspense } from "react";
import { SharedReportRoute } from "@/features/reports/SharedReport";

export const metadata: Metadata = { title: "공유된 면접 리포트 | AI 모의면접", robots: { index: false } };

/** 로그인 없이 보는 공유 리포트 (REQ-SHR-02). 토큰은 클라이언트 컴포넌트가 useParams로 읽는다 */
export default function SharedReportPage() {
  return (
    <Suspense fallback={<p className="p-8 text-zinc-500">리포트를 불러오고 있습니다…</p>}>
      <SharedReportRoute />
    </Suspense>
  );
}
