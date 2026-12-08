import { badgeClass } from "@/lib/ui";
import { ANALYSIS_STATUS_LABEL, type AnalysisStatus } from "./api";

/** 분석 상태: 분석 중은 안내(파랑), 완료는 긍정(초록), 실패는 위험(빨강). 경고색(노랑)은 쓰지 않는다 */
const TONE = { PENDING: "info", DONE: "good", FAILED: "danger" } as const satisfies Record<AnalysisStatus, string>;

export function StatusBadge({ status }: { status: AnalysisStatus }) {
  return <span className={badgeClass(TONE[status])}>{ANALYSIS_STATUS_LABEL[status]}</span>;
}
