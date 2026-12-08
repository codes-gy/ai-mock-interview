import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { readingTimeoutMillis, scheduleReadingEnd } from "./readingTimer";

describe("질문 읽기가 끝난 것으로 보는 시각", () => {
  beforeEach(() => vi.useFakeTimers());
  afterEach(() => vi.useRealTimers());

  it("[REQ-VOI-03] 끝 알림이 오지 않아도 예상 시간이 지나고 브라우저가 더 읽고 있지 않으면 끝난 것으로 본다", () => {
    const done = vi.fn();
    scheduleReadingEnd({ timeoutMs: 1_000, isSpeaking: () => false, onDone: done });

    vi.advanceTimersByTime(999);
    expect(done).not.toHaveBeenCalled();
    vi.advanceTimersByTime(1);
    expect(done).toHaveBeenCalledTimes(1);
  });

  it("[REQ-VOI-03] 예상 시간이 지나도 아직 읽고 있으면 기다렸다가 읽기가 끝나면 끝을 알린다 (질문을 받아 적지 않게)", () => {
    const done = vi.fn();
    let speaking = true;
    scheduleReadingEnd({ timeoutMs: 1_000, isSpeaking: () => speaking, onDone: done });

    vi.advanceTimersByTime(1_600);
    expect(done).not.toHaveBeenCalled();
    speaking = false;
    vi.advanceTimersByTime(500);
    expect(done).toHaveBeenCalledTimes(1);
  });

  it("[REQ-VOI-03] 경계 브라우저가 읽는 중이라고 계속 답해도 예상 시간의 두 배가 지나면 끝난 것으로 본다(멈추지 않게)", () => {
    const done = vi.fn();
    scheduleReadingEnd({ timeoutMs: 1_000, isSpeaking: () => true, onDone: done });

    vi.advanceTimersByTime(1_999);
    expect(done).not.toHaveBeenCalled();
    vi.advanceTimersByTime(501);
    expect(done).toHaveBeenCalledTimes(1);
  });

  it("[REQ-VOI-03] 취소하면 끝을 알리지 않는다 (다시 듣기나 다음 질문)", () => {
    const done = vi.fn();
    const cancel = scheduleReadingEnd({ timeoutMs: 1_000, isSpeaking: () => false, onDone: done });

    cancel();
    vi.advanceTimersByTime(5_000);
    expect(done).not.toHaveBeenCalled();
  });

  it("[REQ-VOI-03] 예상 시간은 글자 수에 비례하고, 문장 사이 쉼과 느린 속도를 생각해 넉넉히 잡는다", () => {
    expect(readingTimeoutMillis("가".repeat(100))).toBe(3_000 + 100 * 250);
  });
});
