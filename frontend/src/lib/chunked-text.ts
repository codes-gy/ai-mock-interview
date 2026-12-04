"use client";

import { useCallback, useEffect, useRef, useState } from "react";

/**
 * 조각으로 오는 텍스트의 점진 표시 (REQ-RT-01–03, Issue #16 방식 B). 면접 스트림 /api/interviews/{id}/stream을 질문 화면과 리포트 화면이 함께 쓴다.
 *
 * 서버는 검사를 통과해 저장된 텍스트만 번호 붙은 조각으로 보내고, 연결하거나 다시 연결하면 완성본을 먼저 보낸다.
 * 화면이 쓰는 원문은 언제나 조회 API 값이고, 이 훅은 그 원문을 얼마나 보여 줄지만 정한다.
 * - 조각은 (키, 순서 번호)로 한 번만 받는다. 같은 조각이 다시 와도 두 번 붙이지 않는다 (REQ-RT-02)
 * - 완성본을 받거나 연결이 끊기면 그 키는 조회 API의 전체 텍스트로 보인다. 덜 받은 조각을 남기지 않는다 (REQ-RT-02, 03)
 * - 조회 API로 이미 다 보인 키([isShown])의 조각은 무시한다. 보이던 글자가 줄어들지 않게 한다
 */
export const interviewStreamPath = (interviewId: number) => `/api/interviews/${interviewId}/stream`;

export interface ChunkedTextOptions {
  chunkEvent: string;
  snapshotEvent: string;
  /** 이벤트 데이터에서 키(질문 ID, 본 질문 번호)를 꺼낸다 */
  keyOf: (data: Record<string, unknown>) => number;
  /** 조회 API로 이미 전체가 보인 키 */
  isShown: (key: number) => boolean;
}

interface Entry {
  parts: (string | undefined)[];
  /** 다 받았거나 완성본을 받았거나 끊겼다. 이때는 조회 API 텍스트를 쓴다 */
  done: boolean;
}

function prefix(entry: Entry): string {
  let text = "";
  for (const part of entry.parts) {
    if (part === undefined) break;
    text += part;
  }
  return text;
}

export interface ShownText {
  text: string;
  streaming: boolean;
}

export function useChunkedText(interviewId: number, enabled: boolean, options: ChunkedTextOptions) {
  const [entries, setEntries] = useState<Record<number, Entry>>({});
  const [latestKey, setLatestKey] = useState<number | null>(null);
  const opts = useRef(options);

  useEffect(() => {
    opts.current = options;
  });

  const { chunkEvent, snapshotEvent } = options;
  useEffect(() => {
    if (!enabled || typeof EventSource === "undefined") return;
    const source = new EventSource(interviewStreamPath(interviewId), { withCredentials: true });

    const onChunk = (message: MessageEvent<string>) => {
      let data: Record<string, unknown>;
      try {
        data = JSON.parse(message.data) as Record<string, unknown>;
      } catch {
        return;
      }
      const key = opts.current.keyOf(data);
      const index = Number(data.index);
      const total = Number(data.total);
      const text = String(data.text ?? "");
      setEntries((prev) => {
        const entry = prev[key];
        if (!entry && opts.current.isShown(key)) return prev; // 이미 다 보였다
        if (entry?.done || entry?.parts[index] !== undefined) return prev; // 끝났거나 받은 조각
        const parts = [...(entry?.parts ?? [])];
        parts[index] = text;
        const received = parts.filter((p) => p !== undefined).length;
        return { ...prev, [key]: { parts, done: received >= total } };
      });
      setLatestKey(key);
    };
    const onSnapshot = (message: MessageEvent<string>) => {
      try {
        const key = opts.current.keyOf(JSON.parse(message.data) as Record<string, unknown>);
        setEntries((prev) => ({ ...prev, [key]: { parts: [], done: true } }));
      } catch {
        // 형식이 다른 이벤트는 무시한다
      }
    };
    // 끊기면 받던 텍스트는 조회 API의 전체 텍스트로 보인다. 다시 연결되면 완성본부터 받는다
    source.onerror = () =>
      setEntries((prev) => Object.fromEntries(Object.entries(prev).map(([key, e]) => [key, { ...e, done: true }])));

    source.addEventListener(chunkEvent, onChunk as EventListener);
    source.addEventListener(snapshotEvent, onSnapshot as EventListener);
    return () => {
      source.removeEventListener(chunkEvent, onChunk as EventListener);
      source.removeEventListener(snapshotEvent, onSnapshot as EventListener);
      source.close();
    };
  }, [interviewId, enabled, chunkEvent, snapshotEvent]);

  /** [key]의 조회 API 원문 [fullText] 중 지금 보여 줄 부분 */
  const display = useCallback(
    (key: number, fullText: string): ShownText => {
      const entry = entries[key];
      if (!entry || entry.done) return { text: fullText, streaming: false };
      return { text: prefix(entry), streaming: true };
    },
    [entries],
  );

  const latest = latestKey === null ? undefined : entries[latestKey];
  /** 아직 받는 중인 가장 최근 키의 앞부분. 조회 API에 아직 없는 텍스트를 미리 보여 줄 때 쓴다 */
  const streaming = latest && !latest.done ? { key: latestKey as number, text: prefix(latest) } : null;
  /** 조각이나 완성본을 하나라도 받았다 */
  const received = Object.keys(entries).length > 0;
  return { display, streaming, received };
}
