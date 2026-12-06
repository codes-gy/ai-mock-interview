import { api, type Schemas } from "@/lib/api/client";

export type JobPostingSummary = Schemas["JobPostingSummary"];
export type JobPostingDetail = Schemas["JobPostingDetail"];
export type AnalysisStatus = JobPostingDetail["analysisStatus"];

/** SSE 이벤트의 resourceType (백엔드 jobposting.application.JOB_POSTING_RESOURCE) */
export const JOB_POSTING_RESOURCE = "JOB_POSTING";

export const ANALYSIS_STATUS_LABEL: Record<AnalysisStatus, string> = {
  PENDING: "분석 중",
  DONE: "분석 완료",
  FAILED: "분석 실패",
};

/** API 호출 결과: 실패하면 오류 본문(Problem Details)을 그대로 던진다 */
async function unwrap<T>(call: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await call;
  if (response.ok) return data as T;
  throw error ?? new Error(`HTTP ${response.status}`);
}

export function listJobPostings() {
  return unwrap(api.GET("/api/job-postings"));
}

export function getJobPosting(id: number) {
  return unwrap(api.GET("/api/job-postings/{id}", { params: { path: { id } } }));
}

export interface RegisterInput {
  /** 공고 페이지 주소. 서버가 읽어 본문을 얻는다 (ADR-017) */
  url: string;
  /** 페이지를 읽지 못했을 때만 붙여 넣은 본문. 보내면 서버는 페이지를 읽지 않는다 */
  rawText: string | null;
  jobRole: string;
  yearsOfExperience: string;
}

export function registerJobPosting(input: RegisterInput) {
  const jobRole = input.jobRole.trim();
  const years = input.yearsOfExperience.trim();
  return unwrap(
    api.POST("/api/job-postings", {
      body: {
        url: input.url.trim(),
        rawText: input.rawText,
        jobRole: jobRole === "" ? null : jobRole,
        yearsOfExperience: years === "" ? null : Number(years),
      },
    }),
  );
}

export function restartAnalysis(id: number) {
  return unwrap(api.POST("/api/job-postings/{id}/analysis", { params: { path: { id } } }));
}

export async function deleteJobPosting(id: number): Promise<void> {
  await unwrap(api.DELETE("/api/job-postings/{id}", { params: { path: { id } } }));
}
