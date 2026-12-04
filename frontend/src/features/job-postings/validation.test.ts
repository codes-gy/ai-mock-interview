import { describe, expect, it } from "vitest";
import { countChars, JOB_POSTING_MESSAGES, validateJobPostingText, validateJobRole, validateYears } from "./validation";

const text = (n: number) => "가".repeat(n);

describe("공고 입력 검증", () => {
  it("[REQ-JD-01] 49자는 거부하고 50자는 허용한다", () => {
    expect(validateJobPostingText(text(49))).toBe(JOB_POSTING_MESSAGES.textLength);
    expect(validateJobPostingText(text(50))).toBeNull();
  });

  it("[REQ-JD-01] 10,000자는 허용하고 10,001자는 거부한다", () => {
    expect(validateJobPostingText(text(10_000))).toBeNull();
    expect(validateJobPostingText(text(10_001))).toBe(JOB_POSTING_MESSAGES.textLength);
  });

  it("[REQ-JD-01] 공백만 입력하면 본문을 입력하라고 안내한다", () => {
    expect(validateJobPostingText("  \n\t ".repeat(30))).toBe(JOB_POSTING_MESSAGES.textRequired);
  });

  it("[REQ-JD-01] 글자 수는 서버처럼 앞뒤 공백을 빼고 코드 포인트로 센다", () => {
    expect(countChars(`   ${text(50)}\n`)).toBe(50);
    expect(validateJobPostingText(`     ${text(49)}     `)).toBe(JOB_POSTING_MESSAGES.textLength);
    expect(countChars("𠀀".repeat(3))).toBe(3); // 보조 평면 문자(한자 확장 B)
  });

  it("[REQ-JD-04] 직무는 50자까지, 연차는 0에서 50 사이 정수만 허용한다", () => {
    expect(validateJobRole(text(50))).toBeNull();
    expect(validateJobRole(text(51))).toBe(JOB_POSTING_MESSAGES.jobRoleLength);
    expect(validateYears("")).toBeNull();
    expect(validateYears("0")).toBeNull();
    expect(validateYears("50")).toBeNull();
    expect(validateYears("51")).toBe(JOB_POSTING_MESSAGES.years);
    expect(validateYears("-1")).toBe(JOB_POSTING_MESSAGES.years);
    expect(validateYears("2.5")).toBe(JOB_POSTING_MESSAGES.years);
  });
});
