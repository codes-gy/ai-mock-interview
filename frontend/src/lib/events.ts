/**
 * 사용자 이벤트 스트림(SSE) 구독 (ADR-012). 브라우저는 같은 출처의 /api/events에 EventSource로 연결한다(쿠키 인증).
 *
 * 이벤트는 "무엇이 바뀌었는지"만 알려 준다. 화면은 이벤트를 받으면 조회 API로 최신 상태를 다시 읽는다.
 * 연결이 끊기거나 열리지 않으면 onError가 불리고, 화면은 조회 API를 주기적으로 불러 상태를 맞춘다(대체 동작).
 */

export const EVENTS_PATH = "/api/events";
export const STATUS_CHANGED = "STATUS_CHANGED";
/** 새 알림이 생겼다 (REQ-NTF-03). resourceId가 알림 번호, status가 알림 종류다 */
export const NOTIFICATION = "NOTIFICATION";

/** 백엔드 common.events.UserEvent와 같은 모양 */
export interface UserEvent {
  type: string;
  resourceType: string;
  resourceId: number;
  status: string;
}

export interface UserEventHandlers {
  onEvent: (event: UserEvent) => void;
  /** 연결(또는 재연결)됨. 연결 전에 지나간 변화를 놓치지 않도록 화면은 이때 상태를 다시 읽는다 */
  onOpen?: () => void;
  /** 연결 실패나 끊김. EventSource가 스스로 재연결을 시도하는 동안에도 불린다 */
  onError?: () => void;
}

/** 구독을 시작하고 해제 함수를 돌려준다. EventSource를 쓸 수 없는 환경이면 바로 onError를 부른다. */
export function subscribeUserEvents(handlers: UserEventHandlers): () => void {
  if (typeof EventSource === "undefined") {
    handlers.onError?.();
    return () => undefined;
  }
  const source = new EventSource(EVENTS_PATH, { withCredentials: true });
  const onStatus = (message: MessageEvent<string>) => {
    try {
      handlers.onEvent(JSON.parse(message.data) as UserEvent);
    } catch {
      // 형식이 다른 이벤트는 무시한다
    }
  };
  source.addEventListener(STATUS_CHANGED, onStatus as EventListener);
  source.addEventListener(NOTIFICATION, onStatus as EventListener);
  source.onopen = () => handlers.onOpen?.();
  source.onerror = () => handlers.onError?.();
  return () => {
    source.removeEventListener(STATUS_CHANGED, onStatus as EventListener);
    source.removeEventListener(NOTIFICATION, onStatus as EventListener);
    source.close();
  };
}
