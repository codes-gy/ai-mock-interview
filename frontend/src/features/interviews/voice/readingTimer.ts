/**
 * 질문 읽기가 끝난 것으로 볼 시각 (REQ-VOI-03). 읽기가 끝나야 듣기를 시작하므로, 너무 일찍 끝났다고 보면
 * 브라우저가 읽는 질문 소리를 답변으로 받아 적는다. 너무 늦으면 듣기가 멈춰 있다.
 * - 보통은 브라우저의 끝 알림으로 끝난다(이 타이머는 그 알림이 오지 않을 때를 위한 것)
 * - [timeoutMs]가 지나도 브라우저가 아직 읽고 있다고 하면 [pollMs]마다 다시 확인한다
 * - 그래도 [timeoutMs]의 두 배가 지나면 끝난 것으로 본다(읽는 중이라는 답이 멈춰 있는 브라우저)
 */

/** 예상 읽기 시간: 글자당 0.25초에 여유 3초. 문장 사이 쉼과 조금 느린 속도(0.95)를 생각해 넉넉히 잡는다 */
export function readingTimeoutMillis(text: string): number {
  return 3_000 + text.length * 250;
}

const POLL_MS = 500;

/** 끝 알림이 없을 때 [onDone]을 부를 타이머를 건다. 돌려준 함수로 취소한다 */
export function scheduleReadingEnd({ timeoutMs, isSpeaking, onDone }: { timeoutMs: number; isSpeaking: () => boolean; onDone: () => void }): () => void {
  const maxMs = timeoutMs * 2;
  let elapsed = 0;
  let timer: ReturnType<typeof setTimeout>;
  const check = (waited: number) => {
    elapsed += waited;
    if (!isSpeaking() || elapsed >= maxMs) return onDone();
    timer = setTimeout(() => check(POLL_MS), POLL_MS);
  };
  timer = setTimeout(() => check(timeoutMs), timeoutMs);
  return () => clearTimeout(timer);
}
