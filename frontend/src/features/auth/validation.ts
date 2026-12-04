/**
 * 가입, 로그인 입력 검증. 사용자 경험용이며 서버가 같은 규칙으로 다시 검증한다. (ADR-002)
 * 규칙은 백엔드 auth.domain.PasswordPolicy / EmailPolicy와 같다.
 */

export const PASSWORD_MIN_LENGTH = 8;
export const PASSWORD_MAX_LENGTH = 72;
/** BCrypt가 쓰는 최대 바이트 수 */
export const PASSWORD_MAX_BYTES = 72;
export const EMAIL_MAX_LENGTH = 254;

const EMAIL_PATTERN = /^[^@\s]+@[^@\s]+\.[^@\s]+$/;

export const VALIDATION_MESSAGES = {
  emailRequired: "이메일을 입력해 주세요.",
  emailFormat: "올바른 이메일 형식이 아닙니다.",
  passwordRequired: "비밀번호를 입력해 주세요.",
  passwordLength: `비밀번호는 ${PASSWORD_MIN_LENGTH}자 이상 ${PASSWORD_MAX_LENGTH}자 이하로 입력해 주세요.`,
  passwordBytes: "비밀번호가 너무 깁니다. 한글 등은 한 글자가 여러 바이트로 계산됩니다.",
} as const;

export function validateEmail(raw: string): string | null {
  const email = raw.trim();
  if (email === "") return VALIDATION_MESSAGES.emailRequired;
  if (email.length > EMAIL_MAX_LENGTH || !EMAIL_PATTERN.test(email)) return VALIDATION_MESSAGES.emailFormat;
  return null;
}

/** 가입용: 길이 규칙까지 검사한다. */
export function validateNewPassword(password: string): string | null {
  if (password === "") return VALIDATION_MESSAGES.passwordRequired;
  // 글자 수는 코드 포인트 기준 (서버의 String.length와 같게 BMP 밖 문자는 2로 센다)
  if (password.length < PASSWORD_MIN_LENGTH || password.length > PASSWORD_MAX_LENGTH) {
    return VALIDATION_MESSAGES.passwordLength;
  }
  if (new TextEncoder().encode(password).length > PASSWORD_MAX_BYTES) return VALIDATION_MESSAGES.passwordBytes;
  return null;
}

/** 로그인용: 비어 있는지만 본다 (규칙을 노출하지 않음). */
export function validateLoginPassword(password: string): string | null {
  return password === "" ? VALIDATION_MESSAGES.passwordRequired : null;
}
