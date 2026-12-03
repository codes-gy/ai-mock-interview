import { describe, expect, it } from "vitest";
import { VALIDATION_MESSAGES, validateEmail, validateLoginPassword, validateNewPassword } from "./validation";

describe("가입 입력 검증", () => {
  it("[REQ-AUTH-01] 비밀번호 7자는 거부한다", () => {
    expect(validateNewPassword("a".repeat(7))).toBe(VALIDATION_MESSAGES.passwordLength);
  });

  it("[REQ-AUTH-01] 비밀번호 8자는 허용한다", () => {
    expect(validateNewPassword("a".repeat(8))).toBeNull();
  });

  it("[REQ-AUTH-01] 비밀번호 72자는 허용하고 73자는 거부한다", () => {
    expect(validateNewPassword("a".repeat(72))).toBeNull();
    expect(validateNewPassword("a".repeat(73))).toBe(VALIDATION_MESSAGES.passwordLength);
  });

  it("[REQ-AUTH-01] 72바이트를 넘는 비밀번호는 72자 이하여도 거부한다 (BCrypt 한계, 서버와 같은 규칙)", () => {
    expect(validateNewPassword("가".repeat(24))).toBeNull(); // 72바이트
    expect(validateNewPassword("가".repeat(25))).toBe(VALIDATION_MESSAGES.passwordBytes); // 75바이트
  });

  it("[REQ-AUTH-01] 빈 비밀번호는 입력을 요청한다", () => {
    expect(validateNewPassword("")).toBe(VALIDATION_MESSAGES.passwordRequired);
  });

  it("[REQ-AUTH-01] 잘못된 이메일 형식을 거부한다", () => {
    for (const email of ["user", "user@", "@example.com", "user@example", "us er@example.com", "a@@b.com"]) {
      expect(validateEmail(email)).toBe(VALIDATION_MESSAGES.emailFormat);
    }
    expect(validateEmail("  ")).toBe(VALIDATION_MESSAGES.emailRequired);
  });

  it("[REQ-AUTH-01] 올바른 이메일은 앞뒤 공백을 무시하고 허용한다", () => {
    expect(validateEmail("user@example.com")).toBeNull();
    expect(validateEmail("  a.b+c@sub.example.co.kr ")).toBeNull();
  });

  it("[REQ-AUTH-01] 이메일 254자는 허용하고 255자는 거부한다", () => {
    const domain = "@example.com";
    expect(validateEmail("a".repeat(254 - domain.length) + domain)).toBeNull();
    expect(validateEmail("a".repeat(255 - domain.length) + domain)).toBe(VALIDATION_MESSAGES.emailFormat);
  });

  it("[REQ-AUTH-02] 로그인 비밀번호는 비어 있는지만 확인한다 (규칙을 노출하지 않음)", () => {
    expect(validateLoginPassword("")).toBe(VALIDATION_MESSAGES.passwordRequired);
    expect(validateLoginPassword("short")).toBeNull();
  });
});
