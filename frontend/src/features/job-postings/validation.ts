/**
 * 공고 입력 검증. 사용자 경험용이며 서버가 같은 규칙으로 다시 검증한다 (ADR-002).
 * 규칙은 백엔드 jobposting.domain.JobPostingPolicy와 같다 (기획서 7장: 공고 본문 50자 이상 10,000자 이하).
 */

/** 공고 주소 최대 길이 (백엔드 PostingUrlPolicy.MAX_LENGTH, ADR-017) */
export const URL_MAX_LENGTH = 2_048;
export const TEXT_MIN_LENGTH = 50;
export const TEXT_MAX_LENGTH = 10_000;
export const JOB_ROLE_MAX_LENGTH = 50;
export const YEARS_MIN = 0;
export const YEARS_MAX = 50;

export const JOB_POSTING_MESSAGES = {
  urlRequired: "공고 주소를 입력해 주세요.",
  urlFormat: "http:// 또는 https://로 시작하는 공고 페이지 주소를 입력해 주세요.",
  urlLength: `공고 주소는 ${URL_MAX_LENGTH.toLocaleString("ko-KR")}자 이하로 입력해 주세요.`,
  fetchFallback: "공고 본문을 아래에 직접 붙여 넣어 주세요.",
  textRequired: "공고 본문을 입력해 주세요.",
  textLength: `공고 본문은 ${TEXT_MIN_LENGTH}자 이상 ${TEXT_MAX_LENGTH.toLocaleString("ko-KR")}자 이하로 입력해 주세요.`,
  jobRoleLength: `직무는 ${JOB_ROLE_MAX_LENGTH}자 이하로 입력해 주세요.`,
  years: `연차는 ${YEARS_MIN}에서 ${YEARS_MAX} 사이의 정수로 입력해 주세요.`,
} as const;

/** 서버와 같은 방식으로 센 글자 수: 앞뒤 공백 제외, 코드 포인트 기준 */
export function countChars(text: string): number {
  return Array.from(text.trim()).length;
}

/** 공고 주소: http, https만, 계정 정보(user:pass@)는 받지 않는다. 서버가 같은 규칙으로 다시 검사한다 */
export function validatePostingUrl(raw: string): string | null {
  const value = raw.trim();
  if (value === "") return JOB_POSTING_MESSAGES.urlRequired;
  if (value.length > URL_MAX_LENGTH) return JOB_POSTING_MESSAGES.urlLength;
  if (!/^https?:\/\//i.test(value)) return JOB_POSTING_MESSAGES.urlFormat;
  try {
    const url = new URL(value);
    // 밑줄이 든 호스트는 표준 주소가 아니라서 서버(PostingUrlPolicy)가 받지 않는다
    if (url.hostname === "" || url.hostname.includes("_") || url.username !== "" || url.password !== "") return JOB_POSTING_MESSAGES.urlFormat;
  } catch {
    return JOB_POSTING_MESSAGES.urlFormat;
  }
  return null;
}

export function validateJobPostingText(text: string): string | null {
  const length = countChars(text);
  if (length === 0) return JOB_POSTING_MESSAGES.textRequired;
  if (length < TEXT_MIN_LENGTH || length > TEXT_MAX_LENGTH) return JOB_POSTING_MESSAGES.textLength;
  return null;
}

export function validateJobRole(jobRole: string): string | null {
  return countChars(jobRole) > JOB_ROLE_MAX_LENGTH ? JOB_POSTING_MESSAGES.jobRoleLength : null;
}

/** 빈 값은 입력하지 않은 것으로 본다 */
export function validateYears(raw: string): string | null {
  const value = raw.trim();
  if (value === "") return null;
  if (!/^\d+$/.test(value)) return JOB_POSTING_MESSAGES.years;
  const years = Number(value);
  return years < YEARS_MIN || years > YEARS_MAX ? JOB_POSTING_MESSAGES.years : null;
}
