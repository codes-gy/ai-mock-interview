import { ANALYSIS_STATUS_LABEL, type AnalysisStatus } from "./api";

const STYLE: Record<AnalysisStatus, string> = {
  PENDING: "bg-amber-100 text-amber-800 dark:bg-amber-950 dark:text-amber-300",
  DONE: "bg-primary-100 text-primary-800 dark:bg-primary-950 dark:text-primary-300",
  FAILED: "bg-red-100 text-red-800 dark:bg-red-950 dark:text-red-300",
};

export function StatusBadge({ status }: { status: AnalysisStatus }) {
  return (
    <span className={`rounded-full px-2 py-0.5 text-xs font-semibold ${STYLE[status]}`}>
      {ANALYSIS_STATUS_LABEL[status]}
    </span>
  );
}
