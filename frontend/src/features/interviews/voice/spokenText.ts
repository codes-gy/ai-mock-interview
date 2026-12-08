/**
 * 질문을 소리 내어 읽을 때 쓰는 말 다듬기 (REQ-VOI-03). 화면 글은 그대로 두고 읽는 말만 바꾼다.
 * - 본 질문은 "첫 번째 질문입니다."처럼 순서를 말하고, 꼬리 질문은 "꼬리 질문입니다."로 시작한다
 * - 질문 글 앞의 [1], Q1. 같은 번호와 따옴표, 괄호 같은 기호는 소리 내지 않는다
 */

const ORDINALS = ["첫", "두", "세", "네", "다섯", "여섯", "일곱", "여덟", "아홉", "열"] as const;

/** 1부터 시작하는 순서를 "첫 번째", "두 번째"처럼 말한다. 이름이 없는 큰 수는 "11번째" */
function ordinal(seq: number): string {
  const name = ORDINALS[seq - 1];
  return name ? `${name} 번째` : `${seq}번째`;
}

/** 질문 글 앞의 번호: [1], [ 1 ], 1., 1), Q1., Q1). 3.5년처럼 바로 숫자가 이어지는 소수는 번호가 아니다 */
const LEADING_NUMBER = /^\s*(?:\[\s*\d+\s*\]|Q?\d+\s*[.)](?!\d))\s*/i;

/** 소리 내지 않을 기호를 빼고 쉼이 필요한 자리는 쉼표로 바꾼다 */
export function cleanForSpeech(text: string): string {
  return text
    .replace(/['"‘’“”`]/g, "")
    .replace(/[()[\]{}<>]/g, ", ")
    .replace(/\s*\/\s*/g, ", ")
    .replace(/\s+/g, " ")
    .replace(/\s+,/g, ",")
    .replace(/,(\s*,)+/g, ",")
    .replace(/^[\s,]+|[\s,]+$/g, "")
    .trim();
}

export function spokenQuestion(question: { seq: number; followUpIndex: number; text: string }): string {
  const lead = question.followUpIndex > 0 ? "꼬리 질문입니다." : `${ordinal(question.seq)} 질문입니다.`;
  const body = cleanForSpeech(question.text.replace(LEADING_NUMBER, ""));
  return body ? `${lead} ${body}` : lead;
}

/**
 * 문장마다 나눈다. 문장을 따로 읽으면 사이에 자연스러운 쉼이 생기고, 긴 글을 한 번에 읽을 때
 * 브라우저가 중간에 끊는 문제(Chrome은 약 15초)도 피한다. 문장 부호 뒤에 공백이나 글 끝이 올 때만 나눠서
 * 3.5나 Node.js 같은 낱말 속 마침표에서는 나누지 않는다.
 */
export function splitSentences(text: string): string[] {
  return text
    .split(/(?<=[.?!。])(?=\s|$)/)
    .map((s) => s.trim())
    .filter((s) => s.length > 0);
}

/**
 * 기기에 있는 음성 중 가장 자연스러운 한국어 음성을 고른다. 신경망 음성(Edge의 Natural, Online, Neural)이 가장 낫고,
 * 그다음 Chrome의 Google 음성, Apple의 고음질(Premium, Enhanced) 음성 순이다. 한국어 음성이 없으면 undefined(브라우저 기본)
 */
export function pickKoreanVoice(voices: readonly SpeechSynthesisVoice[]): SpeechSynthesisVoice | undefined {
  const korean = voices.filter((v) => v.lang.toLowerCase().replace("_", "-").startsWith("ko"));
  const score = (v: SpeechSynthesisVoice) => {
    const name = v.name.toLowerCase();
    let s = 0;
    if (/natural|neural|online/.test(name)) s += 4;
    if (name.includes("google")) s += 3;
    if (/premium|enhanced/.test(name)) s += 2;
    return s;
  };
  return [...korean].sort((a, b) => score(b) - score(a))[0];
}
