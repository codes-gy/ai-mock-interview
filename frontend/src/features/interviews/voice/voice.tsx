"use client";

import { useCallback, useEffect, useRef, useState } from "react";
import { type Listening, useSpeechEngine, type VoiceFailure } from "./speech";

export const VOICE_MESSAGES = {
  denied: "마이크 권한이 없어 음성으로 답할 수 없습니다. 텍스트로 답변해 주세요. 브라우저 설정에서 마이크를 허용하면 다시 쓸 수 있습니다.",
  unsupported: "이 브라우저는 음성 인식을 지원하지 않아 텍스트로 답변합니다.",
  failed: "음성을 알아듣지 못했습니다. 텍스트로 답변하거나 다시 시도해 주세요.",
  privacy: "음성 인식은 브라우저 기능을 씁니다. 브라우저에 따라 말한 소리가 브라우저 회사의 서버로 전송될 수 있습니다.",
  listening: "듣고 있습니다. 말을 마치면 멈추기를 누르세요. 인식한 내용은 제출 전에 고칠 수 있습니다.",
} as const satisfies Record<VoiceFailure | "listening" | "privacy", string>;

/** 질문 읽어 주기 설정을 기억하는 키 (브라우저에만 저장) */
export const READ_ALOUD_KEY = "mockinterview.voice.readAloud";

function readSetting(): boolean {
  if (typeof window === "undefined") return false;
  try {
    return window.localStorage.getItem(READ_ALOUD_KEY) === "on";
  } catch {
    return false; // 저장소를 쓸 수 없는 브라우저(사생활 보호 모드 등)
  }
}

function writeSetting(on: boolean) {
  try {
    window.localStorage.setItem(READ_ALOUD_KEY, on ? "on" : "off");
  } catch {
    // 기억하지 못해도 이번 화면에서는 동작한다
  }
}

/**
 * 질문 읽어 주기 (REQ-VOI-03). 켜 두면 질문이 바뀔 때마다 브라우저 음성 합성으로 읽는다. 기본은 꺼짐이고 설정은 브라우저에 기억한다.
 * [questionKey]가 바뀌면 [text]를 읽는다. 끄거나 화면을 떠나면 읽던 것을 멈춘다.
 */
export function useReadAloud(questionKey: number | null, text: string | null) {
  const engine = useSpeechEngine();
  // 면접 화면은 로그인 확인 뒤 브라우저에서만 그려지므로 처음부터 저장된 설정을 읽는다
  const [on, setOn] = useState(readSetting);
  const latestText = useRef(text);

  useEffect(() => {
    latestText.current = text;
  });

  // 질문 ID가 바뀔 때만 읽는다. 질문 텍스트가 바뀌어도(조회 API로 받은 원문) 같은 질문은 다시 읽지 않는다
  useEffect(() => {
    const current = latestText.current;
    if (!on || questionKey === null || !current || !engine.synthesisSupported) return;
    engine.speak(current);
  }, [on, questionKey, engine]);

  useEffect(() => () => engine.cancelSpeech(), [engine]);

  const toggle = useCallback(
    (next: boolean) => {
      setOn(next);
      writeSetting(next);
      if (!next) engine.cancelSpeech();
    },
    [engine],
  );

  const replay = useCallback(() => {
    if (text) engine.speak(text);
  }, [engine, text]);

  return { supported: engine.synthesisSupported, on, toggle, replay };
}

/**
 * 음성 답변 (REQ-VOI-01, 02). 확정된 인식 결과를 [onText]로 답변 칸에 덧붙이고, 사용자는 고친 뒤 제출한다.
 * 권한 거부, 미지원, 인식 실패면 음성 답변을 멈추고 텍스트 입력으로 바꾼 뒤 이유를 알려 준다.
 */
export function useVoiceAnswer(onText: (text: string) => void) {
  const engine = useSpeechEngine();
  const [listening, setListening] = useState(false);
  const [interim, setInterim] = useState("");
  const [failure, setFailure] = useState<VoiceFailure | null>(engine.recognitionSupported ? null : "unsupported");
  const session = useRef<Listening | null>(null);
  const append = useRef(onText);

  useEffect(() => {
    append.current = onText;
  });

  useEffect(() => () => session.current?.stop(), []);

  const start = useCallback(() => {
    if (session.current) return;
    engine.cancelSpeech(); // 질문 읽어 주기 소리를 답변으로 알아듣지 않게 한다
    setFailure(null);
    setInterim("");
    setListening(true);
    session.current = engine.listen({
      onInterim: setInterim,
      onFinal: (text) => {
        const trimmed = text.trim();
        if (trimmed) append.current(trimmed);
      },
      onError: (kind) => setFailure(kind),
      onEnd: () => {
        session.current = null;
        setListening(false);
        setInterim("");
      },
    });
  }, [engine]);

  const stop = useCallback(() => session.current?.stop(), []);

  /** 권한 거부와 미지원은 이 화면에서 다시 시도해도 같으므로 음성 답변을 숨긴다 */
  const available = failure !== "denied" && failure !== "unsupported";
  return { available, listening, interim, failure, start, stop };
}
