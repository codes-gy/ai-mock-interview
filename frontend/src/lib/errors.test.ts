import { describe, expect, it } from "vitest";
import { ERROR_MESSAGES, NETWORK_ERROR_MESSAGE, toUserMessage } from "./errors";

describe("toUserMessage", () => {
  it("[TECH] 알려진 오류 코드는 해당 메시지로 바꾼다", () => {
    expect(toUserMessage({ code: "CREDIT_INSUFFICIENT", status: 402 })).toBe(ERROR_MESSAGES.CREDIT_INSUFFICIENT);
    expect(toUserMessage({ code: "SHARE_EXPIRED", status: 410 })).toBe(ERROR_MESSAGES.SHARE_EXPIRED);
  });

  it("[REQ-LLM-08] 요청 한도(429)는 서버가 알려 준 이유를 보여 주고, 이유가 없으면 기본 메시지를 쓴다", () => {
    const detail = "AI 분석은 하루 20회까지 할 수 있습니다. 한국 시간 자정에 초기화됩니다";
    expect(toUserMessage({ code: "RATE_LIMITED", status: 429, detail })).toBe(detail);
    expect(toUserMessage({ code: "RATE_LIMITED", status: 429, detail: "" })).toBe(ERROR_MESSAGES.RATE_LIMITED);
    expect(toUserMessage({ code: "RATE_LIMITED", status: 429 })).toBe(ERROR_MESSAGES.RATE_LIMITED);
  });

  it("[TECH] 알 수 없는 코드나 형식은 일반 오류 메시지로 처리한다", () => {
    expect(toUserMessage({ code: "SOMETHING_NEW" })).toBe(ERROR_MESSAGES.INTERNAL_ERROR);
    expect(toUserMessage("문자열 오류")).toBe(ERROR_MESSAGES.INTERNAL_ERROR);
    expect(toUserMessage(null)).toBe(ERROR_MESSAGES.INTERNAL_ERROR);
    expect(toUserMessage(undefined)).toBe(ERROR_MESSAGES.INTERNAL_ERROR);
  });

  it("[TECH] fetch 실패(TypeError)는 네트워크 오류 메시지로 처리한다", () => {
    expect(toUserMessage(new TypeError("Failed to fetch"))).toBe(NETWORK_ERROR_MESSAGE);
  });

  it("[TECH] 백엔드 ErrorCode와 같은 코드 목록을 가진다", () => {
    expect(Object.keys(ERROR_MESSAGES).sort()).toEqual(
      [
        "CREDIT_INSUFFICIENT", "DUPLICATE", "FORBIDDEN", "INTERNAL_ERROR", "INVALID_STATE", "LLM_UNAVAILABLE",
        "NOT_FOUND", "PAYMENT_DECLINED", "PAYMENT_TIMEOUT", "RATE_LIMITED", "SHARE_EXPIRED", "UNAUTHENTICATED",
        "VALIDATION_FAILED", "RESUME_ORIGINAL_PURGED", "JOB_POSTING_FETCH_FAILED",
      ].sort(),
    );
  });
});
