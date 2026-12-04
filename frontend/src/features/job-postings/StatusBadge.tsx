import { ANALYSIS_STATUS_LABEL, type AnalysisStatus } from "./api";

const STYLE: Record<AnalysisStatus, string> = {
  PENDING: "bg-amber-100 text-amber-800 dark:bg-amber-950 dark:text-amber-300",
  DONE: "bg-emerald-100 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-300",
  FAILED: "bg-red-100 text-red-800 dark:bg-red-950 dark:text-red-300",
};

export function StatusBadge({ status }: { status: AnalysisStatus }) {
  return (
    <span className={`rounded-full px-2 py-0.5 text-xs font-semibold ${STYLE[status]}`}>
      {ANALYSIS_STATUS_LABEL[status]}
    </span>
  );
}
