/**
 * 이력서 입력 검증. 사용자 경험용이며 서버가 같은 규칙으로 다시 검증한다 (ADR-002).
 * 규칙은 백엔드 resume.domain.ResumePolicy와 같다 (기획서 7장: PDF 5MB, 텍스트 20,000자).
 */

export const MAX_FILE_BYTES = 5 * 1024 * 1024;
export const TEXT_MAX_LENGTH = 20_000;

export const RESUME_MESSAGES = {
  fileRequired: "이력서 PDF를 골라 주세요.",
  fileType: "PDF 파일만 올릴 수 있습니다.",
  fileSize: "PDF는 5MB 이하여야 합니다.",
  textRequired: "이력서 내용을 붙여 넣어 주세요.",
  textLength: `이력서 텍스트는 ${TEXT_MAX_LENGTH.toLocaleString("ko-KR")}자 이하로 입력해 주세요.`,
} as const;

/** 서버와 같은 방식으로 센 글자 수: 앞뒤 공백 제외, 코드 포인트 기준 */
export function countChars(text: string): number {
  return Array.from(text.trim()).length;
}

export function validateFile(file: File | null): string | null {
  if (!file) return RESUME_MESSAGES.fileRequired;
  const isPdf = file.type === "application/pdf" || file.name.toLowerCase().endsWith(".pdf");
  if (!isPdf) return RESUME_MESSAGES.fileType;
  if (file.size > MAX_FILE_BYTES) return RESUME_MESSAGES.fileSize;
  return null;
}

export function validateText(text: string): string | null {
  const length = countChars(text);
  if (length === 0) return RESUME_MESSAGES.textRequired;
  if (length > TEXT_MAX_LENGTH) return RESUME_MESSAGES.textLength;
  return null;
}
