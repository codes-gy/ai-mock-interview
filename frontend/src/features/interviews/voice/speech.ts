"use client";

import { createContext, useContext } from "react";
import { pickKoreanVoice, splitSentences } from "./spokenText";

/**
 * 음성 면접 (REQ-VOI-01–03, Issue #21). 브라우저 음성 인식(Web Speech API)과 음성 합성을 이 인터페이스 뒤에 둔다.
 * 화면은 [SpeechEngine]만 쓰고, 테스트는 [SpeechEngineContext]로 가짜 구현을 넣는다. 서버는 바뀌지 않는다(답변은 텍스트로 보낸다).
 */

/** 음성 답변을 쓸 수 없게 된 이유. 어느 경우든 텍스트 입력으로 바꾼다 (REQ-VOI-02) */
export type VoiceFailure = "denied" | "unsupported" | "failed";

export interface ListenHandlers {
  /** 아직 확정되지 않은 인식 결과 (화면에 미리 보여 주기만 한다) */
  onInterim: (text: string) => void;
  /** 확정된 인식 결과. 답변 칸에 덧붙인다 */
  onFinal: (text: string) => void;
  onError: (failure: VoiceFailure) => void;
  /** 인식이 끝났다 (멈춤, 오류, 브라우저가 스스로 끝냄) */
  onEnd: () => void;
}

export interface Listening {
  stop: () => void;
}

export interface SpeechEngine {
  readonly recognitionSupported: boolean;
  /** 마이크 권한을 확인한 뒤 인식을 시작한다 */
  listen: (handlers: ListenHandlers) => Listening;
  readonly synthesisSupported: boolean;
  /** 읽기가 끝나면(중간에 끊겨도) [onEnd]를 부른다. 음성 합성이 없으면 바로 부른다 */
  speak: (text: string, onEnd?: () => void) => void;
  /** 아직 읽고 있거나 읽을 문장이 남았는지 */
  speaking: () => boolean;
  cancelSpeech: () => void;
}

interface RecognitionResultLike {
  isFinal: boolean;
  0: { transcript: string };
}

interface RecognitionLike {
  lang: string;
  continuous: boolean;
  interimResults: boolean;
  onresult: ((event: { resultIndex: number; results: ArrayLike<RecognitionResultLike> }) => void) | null;
  onerror: ((event: { error: string }) => void) | null;
  onend: (() => void) | null;
  start: () => void;
  stop: () => void;
  abort: () => void;
}

type RecognitionConstructor = new () => RecognitionLike;

function recognitionConstructor(): RecognitionConstructor | undefined {
  if (typeof window === "undefined") return undefined;
  const w = window as unknown as { SpeechRecognition?: RecognitionConstructor; webkitSpeechRecognition?: RecognitionConstructor };
  return w.SpeechRecognition ?? w.webkitSpeechRecognition;
}

/** Web Speech API 오류 코드를 화면 안내 종류로 바꾼다 */
export function failureOf(error: string): VoiceFailure {
  if (error === "not-allowed" || error === "service-not-allowed") return "denied";
  return "failed"; // no-speech, audio-capture, network, aborted 등
}

/** 마이크 권한을 먼저 묻는다. 거부되면 denied, 마이크가 없거나 열 수 없으면 failed */
async function checkMicrophone(): Promise<VoiceFailure | null> {
  if (typeof navigator === "undefined" || !navigator.mediaDevices?.getUserMedia) return null; // 인식 쪽에서 다시 확인된다
  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    stream.getTracks().forEach((t) => t.stop());
    return null;
  } catch (e) {
    const name = (e as { name?: string } | undefined)?.name;
    return name === "NotAllowedError" || name === "SecurityError" ? "denied" : "failed";
  }
}

/** 읽기 속도. 1이 브라우저 기본이고, 면접 질문은 또렷하게 들리도록 조금 느리게 읽는다 */
const SPEECH_RATE = 0.95;

/** 실제 브라우저 구현 */
export function browserSpeechEngine(): SpeechEngine {
  const Recognition = recognitionConstructor();
  const synthesis = typeof window !== "undefined" && "speechSynthesis" in window ? window.speechSynthesis : undefined;
  // Chrome은 음성 목록을 늦게 채운다. 미리 불러 두어 첫 질문부터 고른 음성으로 읽게 한다
  synthesis?.getVoices();
  synthesis?.addEventListener?.("voiceschanged", () => synthesis.getVoices());
  return {
    recognitionSupported: Recognition !== undefined,
    listen(handlers) {
      let recognition: RecognitionLike | null = null;
      let stopped = false;
      let ended = false;
      const end = () => {
        if (ended) return;
        ended = true;
        handlers.onEnd();
      };
      const fail = (failure: VoiceFailure) => {
        if (ended) return;
        handlers.onError(failure);
        end();
      };
      if (!Recognition) {
        queueMicrotask(() => fail("unsupported"));
        return { stop: () => undefined };
      }
      void checkMicrophone().then((failure) => {
        if (stopped) return end();
        if (failure) return fail(failure);
        recognition = new Recognition();
        recognition.lang = "ko-KR";
        recognition.continuous = true;
        recognition.interimResults = true;
        recognition.onresult = (event) => {
          let interim = "";
          for (let i = event.resultIndex; i < event.results.length; i++) {
            const result = event.results[i];
            if (result.isFinal) handlers.onFinal(result[0].transcript);
            else interim += result[0].transcript;
          }
          handlers.onInterim(interim);
        };
        recognition.onerror = (event) => fail(failureOf(event.error));
        recognition.onend = end;
        try {
          recognition.start();
        } catch {
          fail("failed");
        }
      });
      return {
        stop: () => {
          stopped = true;
          if (recognition) recognition.stop();
        },
      };
    },
    synthesisSupported: synthesis !== undefined,
    speak(text, onEnd) {
      if (!synthesis) {
        if (onEnd) queueMicrotask(onEnd);
        return;
      }
      synthesis.cancel();
      // 문장마다 따로 읽어 사이에 쉼을 두고, 가장 자연스러운 한국어 음성을 조금 느리게 쓴다 (또렷하게)
      const voice = pickKoreanVoice(synthesis.getVoices());
      const sentences = splitSentences(text);
      if (sentences.length === 0) {
        if (onEnd) queueMicrotask(onEnd);
        return;
      }
      let called = false;
      const done = () => {
        if (called) return;
        called = true;
        onEnd?.();
      };
      sentences.forEach((sentence, i) => {
        const utterance = new SpeechSynthesisUtterance(sentence);
        utterance.lang = "ko-KR";
        if (voice) utterance.voice = voice;
        utterance.rate = SPEECH_RATE;
        utterance.pitch = 1;
        // 중간 문장에서 오류가 나면(취소 포함) 거기서 끝난 것으로 본다. 정상이면 마지막 문장이 끝날 때 끝이다
        utterance.onerror = done;
        if (i === sentences.length - 1) utterance.onend = done;
        synthesis.speak(utterance);
      });
    },
    speaking() {
      return synthesis ? synthesis.speaking || synthesis.pending : false;
    },
    cancelSpeech() {
      synthesis?.cancel();
    },
  };
}

/** 화면이 쓸 엔진. 기본값은 실제 브라우저 구현을 처음 쓸 때 만든다 */
let defaultEngine: SpeechEngine | null = null;
export const SpeechEngineContext = createContext<SpeechEngine | null>(null);

export function useSpeechEngine(): SpeechEngine {
  const provided = useContext(SpeechEngineContext);
  if (provided) return provided;
  if (typeof window === "undefined") return browserSpeechEngine(); // 서버 렌더링에서는 기억하지 않는다
  defaultEngine ??= browserSpeechEngine();
  return defaultEngine;
}
