import { describe, expect, it } from "vitest";
import { cleanForSpeech, pickKoreanVoice, spokenQuestion, splitSentences } from "./spokenText";

describe("질문을 소리 내어 읽을 문장", () => {
  it("[REQ-VOI-03] 본 질문은 순서를 \"첫 번째 질문입니다.\"처럼 말한 뒤 읽고, 화면 글의 [1] 같은 번호는 읽지 않는다", () => {
    expect(spokenQuestion({ seq: 1, followUpIndex: 0, text: "[1] 이력서의 경험 중 '문제 해결' 역량을 가장 잘 보여 준 프로젝트를 설명해 주세요." })).toBe(
      "첫 번째 질문입니다. 이력서의 경험 중 문제 해결 역량을 가장 잘 보여 준 프로젝트를 설명해 주세요.",
    );
    expect(spokenQuestion({ seq: 2, followUpIndex: 0, text: "협업하며 갈등을 푼 경험을 말해 주세요." })).toBe("두 번째 질문입니다. 협업하며 갈등을 푼 경험을 말해 주세요.");
    expect(spokenQuestion({ seq: 10, followUpIndex: 0, text: "Q10. 마지막으로 하고 싶은 말이 있나요?" })).toBe("열 번째 질문입니다. 마지막으로 하고 싶은 말이 있나요?");
  });

  it("[REQ-VOI-03] 꼬리 질문은 \"꼬리 질문입니다.\"로 시작한다", () => {
    expect(spokenQuestion({ seq: 1, followUpIndex: 1, text: "그 상황에서 본인이 맡은 역할은 무엇이었나요?" })).toBe(
      "꼬리 질문입니다. 그 상황에서 본인이 맡은 역할은 무엇이었나요?",
    );
  });

  it("[REQ-VOI-03] 경계 질문이 소수(3.5년)로 시작하면 번호로 보지 않고 그대로 읽는다", () => {
    expect(spokenQuestion({ seq: 1, followUpIndex: 0, text: "3.5년 동안 맡은 프로젝트를 설명해 주세요." })).toBe(
      "첫 번째 질문입니다. 3.5년 동안 맡은 프로젝트를 설명해 주세요.",
    );
    expect(spokenQuestion({ seq: 2, followUpIndex: 0, text: "2) 장애 경험을 말해 주세요." })).toBe("두 번째 질문입니다. 장애 경험을 말해 주세요.");
  });

  it("[REQ-VOI-03] 경계 순서 이름이 없는 큰 번호는 숫자로 말한다", () => {
    expect(spokenQuestion({ seq: 11, followUpIndex: 0, text: "질문" })).toBe("11번째 질문입니다. 질문");
  });

  it("[REQ-VOI-03] 따옴표, 괄호 같은 기호는 소리 내지 않고 안의 말만 읽는다", () => {
    expect(cleanForSpeech("‘장애 대응’ 경험(STAR 방식)을 \"구체적으로\" 말해 주세요 / 예시 포함")).toBe("장애 대응 경험, STAR 방식, 을 구체적으로 말해 주세요, 예시 포함");
  });
});

describe("문장 나누기", () => {
  it("[REQ-VOI-03] 마침표, 물음표, 느낌표마다 나눠 문장 사이에 쉼이 생기게 한다", () => {
    expect(splitSentences("첫 번째 질문입니다. 어떤 일을 했나요? 결과도 말해 주세요!")).toEqual(["첫 번째 질문입니다.", "어떤 일을 했나요?", "결과도 말해 주세요!"]);
  });

  it("[REQ-VOI-03] 경계 기술 이름 속 마침표(Node.js, Vue.js)에서는 나누지 않는다", () => {
    expect(splitSentences("Node.js와 Vue.js 경험을 말해 주세요. 어려웠던 점은요?")).toEqual(["Node.js와 Vue.js 경험을 말해 주세요.", "어려웠던 점은요?"]);
  });

  it("[REQ-VOI-03] 경계 숫자 속 마침표(3.5배)는 나누지 않고, 빈 문장은 버린다", () => {
    expect(splitSentences("응답 시간을 3.5배 줄였나요?  ")).toEqual(["응답 시간을 3.5배 줄였나요?"]);
    expect(splitSentences("   ")).toEqual([]);
  });
});

describe("한국어 음성 고르기", () => {
  const voice = (name: string, lang: string, localService = true) => ({ name, lang, localService, voiceURI: name, default: false }) as SpeechSynthesisVoice;

  it("[REQ-VOI-03] 한국어 음성 중 자연스러운 신경망 음성(Natural, Online, Neural)을 먼저, 그다음 Google 음성을 고른다", () => {
    const voices = [
      voice("Microsoft Heami - Korean (Korea)", "ko-KR"),
      voice("Google 한국의", "ko-KR", false),
      voice("Microsoft SunHi Online (Natural) - Korean (Korea)", "ko-KR", false),
      voice("Microsoft Aria Online (Natural) - English (United States)", "en-US", false),
    ];
    expect(pickKoreanVoice(voices)?.name).toBe("Microsoft SunHi Online (Natural) - Korean (Korea)");
    expect(pickKoreanVoice(voices.filter((v) => !v.name.includes("SunHi")))?.name).toBe("Google 한국의");
  });

  it("[REQ-VOI-03] 경계 한국어 음성이 없으면 고르지 않는다(브라우저 기본 음성을 쓴다)", () => {
    expect(pickKoreanVoice([voice("Samantha", "en-US")])).toBeUndefined();
    expect(pickKoreanVoice([])).toBeUndefined();
    expect(pickKoreanVoice([voice("유나", "ko_KR")])?.name).toBe("유나");
  });
});
