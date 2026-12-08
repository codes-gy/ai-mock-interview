import { api, type Schemas } from "@/lib/api/client";

export type ResumeSummary = Schemas["ResumeSummary"];
export type ResumeDetail = Schemas["ResumeDetail"];
export type GapAnalysis = Schemas["GapAnalysisView"];

/** SSE 이벤트의 resourceType (백엔드 resume.application.RESUME_RESOURCE). 경험 추출과 부족 역량 분석이 함께 쓴다 */
export const RESUME_RESOURCE = "RESUME";

/** API 호출 결과: 실패하면 오류 본문(Problem Details)을 그대로 던진다 */
async function unwrap<T>(call: Promise<{ data?: T; error?: unknown; response: Response }>): Promise<T> {
  const { data, error, response } = await call;
  if (response.ok) return data as T;
  throw error ?? new Error(`HTTP ${response.status}`);
}

export function listResumes() {
  return unwrap(api.GET("/api/resumes"));
}

export function getResume(id: number) {
  return unwrap(api.GET("/api/resumes/{id}", { params: { path: { id } } }));
}

export interface UploadInput {
  file: File;
  title?: string;
}

/** 업로드 양식: PDF와 제목만 담는다(이력서는 PDF로만 받는다, ADR-016). 제목은 비어 있으면 넣지 않는다 */
export function buildResumeForm(input: UploadInput): FormData {
  const form = new FormData();
  form.append("file", input.file);
  if (input.title?.trim()) form.append("title", input.title.trim());
  return form;
}

/** multipart/form-data로 보낸다 */
export function uploadResume(input: UploadInput) {
  const form = buildResumeForm(input);
  return unwrap(
    api.POST("/api/resumes", {
      // 생성된 타입은 필드 객체지만 실제 본문은 FormData다. 브라우저가 경계(boundary)를 붙이도록 그대로 보낸다
      body: form as unknown as Schemas["ResumeUploadForm"],
      bodySerializer: (body) => body as unknown as FormData,
    }),
  );
}

/** 원본 PDF 주소 (REQ-RES-05). 같은 사이트의 /api 프록시를 거쳐 로그인 쿠키로 받는다 */
export function resumeOriginalUrl(id: number): string {
  return `/api/resumes/${id}/original`;
}

export async function deleteResume(id: number): Promise<void> {
  await unwrap(api.DELETE("/api/resumes/{id}", { params: { path: { id } } }));
}

export function restartResumeAnalysis(id: number) {
  return unwrap(api.POST("/api/resumes/{id}/analysis", { params: { path: { id } } }));
}

export function requestGapAnalysis(id: number, jobPostingId: number) {
  return unwrap(api.POST("/api/resumes/{id}/gap-analyses", { params: { path: { id } }, body: { jobPostingId } }));
}

/** 요청한 적이 없으면 null */
export async function getGapAnalysis(id: number, jobPostingId: number): Promise<GapAnalysis | null> {
  const { data, error, response } = await api.GET("/api/resumes/{id}/gap-analyses/{jobPostingId}", {
    params: { path: { id, jobPostingId } },
  });
  if (response.ok) return data as GapAnalysis;
  if (response.status === 404) return null;
  throw error ?? new Error(`HTTP ${response.status}`);
}
