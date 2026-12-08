"use client";

import { readingTimeoutMillis, scheduleReadingEnd } from "./readingTimer";
import { useCallback, useEffect, useRef, useState } from "react";
import { type Listening, useSpeechEngine, type VoiceFailure } from "./speech";

export const VOICE_MESSAGES = {
  denied: "마이크 권한이 없어 음성으로 답할 수 없습니다. 텍스트로 답변해 주세요. 브라우저 설정에서 마이크를 허용하면 다시 쓸 수 있습니다.",
  unsupported: "이 브라우저는 음성 인식을 지원하지 않아 텍스트로 답변합니다.",
  failed: "음성을 알아듣지 못했습니다. 텍스트로 답변하거나 다시 시도해 주세요.",
  privacy: "음성 인식은 브라우저 기능을 씁니다. 브라우저에 따라 말한 소리가 브라우저 회사의 서버로 전송될 수 있습니다.",
  waiting: "질문을 읽고 있습니다. 다 읽으면 바로 답변을 듣기 시작합니다.",
  listening: "듣고 있습니다. 말을 마치면 '말하기 끝'을 누르세요. 받아 적은 내용은 제출 전에 고칠 수 있습니다.",
  ready: "받아 적은 답변을 확인하고 고친 뒤 제출하세요.",
} as const satisfies Record<VoiceFailure | "listening" | "privacy" | "waiting" | "ready", string>;

/** 질문 읽어 주기 설정을 기억하는 키 (브라우저에만 저장) */
export const READ_ALOUD_KEY = "mockinterview.voice.readAloud";

/** 질문 읽어 주기는 기본으로 켜져 있다. 끈 적이 있으면 끈 상태를 기억한다 */
function readSetting(): boolean {
  if (typeof window === "undefined") return true;
  try {
    return window.localStorage.getItem(READ_ALOUD_KEY) !== "off";
  } catch {
    return true; // 저장소를 쓸 수 없는 브라우저(사생활 보호 모드 등)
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
 * 질문 읽어 주기 설정 (REQ-VOI-03). 기본으로 켜져 있고, 끄면 브라우저에 기억한다.
 * 읽기 자체는 질문마다 [useQuestionReading]이 한다.
 */
export function useReadAloudSetting() {
  const engine = useSpeechEngine();
  // 면접 화면은 로그인 확인 뒤 브라우저에서만 그려지므로 처음부터 저장된 설정을 읽는다
  const [on, setOn] = useState(readSetting);
  const toggle = useCallback(
    (next: boolean) => {
      setOn(next);
      writeSetting(next);
      if (!next) engine.cancelSpeech();
    },
    [engine],
  );
  return { supported: engine.synthesisSupported, on, toggle };
}

/** 읽기가 끝났다는 신호가 오지 않을 때(브라우저에 따라 끝 알림을 빠뜨린다) 넉넉히 기다리는 시간 */

/**
 * 질문 하나를 읽는다 (REQ-VOI-03, REQ-VOI-01). 화면이 그려지면 [text]를 읽고, 다 읽으면 [onDone]을 부른다.
 * 읽기가 꺼져 있거나 음성 합성이 없으면 바로 끝난 것으로 본다. 끝 알림이 오지 않아도 시간이 지나면 끝난 것으로 본다.
 * [replay]는 다시 읽고, 다 읽으면 다시 [onDone]을 부른다.
 */
export function useQuestionReading(text: string, readAloud: boolean, onDone: () => void) {
  const engine = useSpeechEngine();
  const willRead = readAloud && engine.synthesisSupported;
  const [reading, setReading] = useState(willRead);
  const done = useRef(onDone);
  const round = useRef(0);

  useEffect(() => {
    done.current = onDone;
  });

  // 처음 읽기는 reading이 이미 true로 시작하므로, 상태를 바꾸지 않고 읽기만 시작한다
  const begin = useCallback(() => {
    const id = ++round.current;
    let finished = false;
    const finish = () => {
      if (finished || id !== round.current) return; // 다시 읽기나 끄기로 지난 읽기는 무시한다
      finished = true;
      setReading(false);
      done.current();
    };
    engine.speak(text, finish);
    // 끝 알림이 오지 않을 때만 쓰는 타이머. 시간이 지나도 아직 읽고 있으면 기다린다(질문 소리를 받아 적지 않게)
    return scheduleReadingEnd({ timeoutMs: readingTimeoutMillis(text), isSpeaking: () => engine.speaking(), onDone: finish });
  }, [engine, text]);

  /** 다시 읽기: 읽는 중으로 바꾸고 처음부터 읽는다 */
  const read = useCallback(() => {
    setReading(true);
    begin();
  }, [begin]);

  // 질문이 화면에 나오면 한 번 읽는다(질문마다 이 컴포넌트를 새로 그린다)
  useEffect(() => {
    if (!willRead) {
      queueMicrotask(() => done.current());
      return;
    }
    return begin();
    // 처음 그릴 때만 읽는다. 읽기 설정을 바꿔도 지금 질문을 처음부터 다시 읽지 않는다
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  useEffect(
    () => () => {
      round.current++;
      engine.cancelSpeech();
    },
    [engine],
  );

  /** 읽기를 그만두고 바로 다음 단계(듣기)로 넘어간다 */
  const skip = useCallback(() => {
    if (!reading) return;
    round.current++;
    engine.cancelSpeech();
    setReading(false);
    done.current();
  }, [engine, reading]);

  return { reading, replay: read, skip, canReplay: engine.synthesisSupported };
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
