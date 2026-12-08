/**
 * 이력서 입력 검증. 사용자 경험용이며 서버가 같은 규칙으로 다시 검증한다 (ADR-002).
 * 규칙은 백엔드 resume.domain.ResumePolicy와 같다 (기획서 7장: PDF 5MB). 이력서는 PDF로만 받는다(ADR-016).
 * 추출한 텍스트 길이(20,000자)는 PDF를 읽어야 알 수 있어 서버만 검사한다.
 */

export const MAX_FILE_BYTES = 5 * 1024 * 1024;

export const RESUME_MESSAGES = {
  fileRequired: "이력서 PDF를 골라 주세요.",
  fileType: "PDF 파일만 올릴 수 있습니다.",
  fileSize: "PDF는 5MB 이하여야 합니다.",
} as const;

export function validateFile(file: File | null): string | null {
  if (!file) return RESUME_MESSAGES.fileRequired;
  const isPdf = file.type === "application/pdf" || file.name.toLowerCase().endsWith(".pdf");
  if (!isPdf) return RESUME_MESSAGES.fileType;
  if (file.size > MAX_FILE_BYTES) return RESUME_MESSAGES.fileSize;
  return null;
}
