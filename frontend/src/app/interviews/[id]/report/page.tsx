import type { Metadata } from "next";
import { Suspense } from "react";
import { ReportRoute } from "@/features/reports/ReportPage";

export const metadata: Metadata = { title: "면접 리포트 | AI 모의면접" };

/** id는 클라이언트 컴포넌트가 useParams로 읽는다. 경로 값은 요청 시점에만 알 수 있으므로 Suspense로 감싼다. */
export default function ReportPageRoute() {
  return (
    <Suspense fallback={<p className="p-8 text-zinc-500">리포트를 불러오고 있습니다…</p>}>
      <ReportRoute />
    </Suspense>
  );
}
