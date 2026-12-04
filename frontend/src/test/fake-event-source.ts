import { vi } from "vitest";

/**
 * 테스트용 EventSource. jsdom에는 EventSource가 없으므로 이 구현을 전역에 넣고,
 * 테스트가 서버 역할을 맡아 연결 성공, 이벤트, 연결 실패를 직접 일으킨다.
 * REST 응답은 MSW가, SSE 스트림은 이 구현이 흉내 낸다.
 */
export class FakeEventSource extends EventTarget {
  static instances: FakeEventSource[] = [];

  readonly url: string;
  readonly withCredentials: boolean;
  onopen: ((event: Event) => void) | null = null;
  onerror: ((event: Event) => void) | null = null;
  closed = false;

  constructor(url: string | URL, init?: EventSourceInit) {
    super();
    this.url = String(url);
    this.withCredentials = init?.withCredentials ?? false;
    FakeEventSource.instances.push(this);
  }

  /** 서버가 연결을 받아들임 */
  open() {
    this.onopen?.(new Event("open"));
  }

  /** 서버가 이름 있는 이벤트를 보냄 */
  emit(type: string, data: unknown) {
    this.dispatchEvent(new MessageEvent(type, { data: JSON.stringify(data) }));
  }

  /** 연결 실패나 끊김 */
  fail() {
    this.onerror?.(new Event("error"));
  }

  close() {
    this.closed = true;
  }

  /** 가장 최근에 연 [url]의 EventSource. 기본은 사용자 이벤트 스트림이다(면접 화면은 질문 스트림도 함께 연다) */
  static latest(url = "/api/events"): FakeEventSource {
    const source = FakeEventSource.instances.filter((s) => s.url === url).at(-1);
    if (!source) throw new Error(`열린 EventSource가 없습니다: ${url}`);
    return source;
  }

  static install() {
    FakeEventSource.instances = [];
    vi.stubGlobal("EventSource", FakeEventSource);
  }
}
