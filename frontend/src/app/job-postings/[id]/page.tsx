import type { Metadata } from "next";
import { Suspense } from "react";
import { JobPostingDetailRoute } from "@/features/job-postings/JobPostingDetail";

export const metadata: Metadata = { title: "공고 상세 | AI 모의면접" };

/**
 * id는 클라이언트 컴포넌트가 useParams로 읽는다 (로그인 확인과 데이터 조회가 모두 브라우저에서 일어난다).
 * 경로 값은 요청 시점에만 알 수 있으므로 Suspense로 감싸 정적 껍데기만 미리 렌더링한다.
 */
export default function JobPostingDetailPage() {
  return (
    <Suspense fallback={<p className="p-8 text-zinc-500">공고를 불러오고 있습니다…</p>}>
      <JobPostingDetailRoute />
    </Suspense>
  );
}
