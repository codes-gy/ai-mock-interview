/**
 * 액세스 토큰이 만료되어 401을 받으면 리프레시 토큰으로 한 번 갱신하고 원래 요청을 다시 보낸다. (ADR-003)
 *
 * - 동시에 여러 요청이 401을 받아도 갱신 요청은 한 번만 보낸다(진행 중인 갱신을 함께 기다림).
 * - 요청을 보낸 뒤에 이미 다른 요청이 갱신을 끝냈다면 갱신 없이 바로 다시 보낸다.
 * - 갱신이 실패하거나 재시도도 401이면 그 응답을 그대로 돌려준다(무한 반복 없음). 화면이 로그인 페이지로 보낸다.
 * - 토큰은 HttpOnly 쿠키라 자바스크립트가 읽지 않는다. 갱신 응답의 Set-Cookie를 브라우저가 저장한다.
 */

export const REFRESH_PATH = "/api/auth/refresh";

/** 401이 "로그인 실패" 자체를 뜻하는 경로. 이 응답으로는 갱신하지 않는다. */
const NO_REFRESH_PATHS = new Set([
  "/api/auth/login",
  "/api/auth/signup",
  "/api/auth/demo",
  "/api/auth/logout",
  REFRESH_PATH,
]);

let refreshGeneration = 0;
let inflight: Promise<boolean> | null = null;

function refreshSession(origin: string): Promise<boolean> {
  inflight ??= globalThis
    .fetch(new Request(new URL(REFRESH_PATH, origin), { method: "POST", credentials: "include" }))
    .then((response) => {
      if (response.ok) refreshGeneration += 1;
      return response.ok;
    })
    .catch(() => false)
    .finally(() => {
      inflight = null;
    });
  return inflight;
}

export async function fetchWithRefresh(request: Request): Promise<Response> {
  const url = new URL(request.url);
  if (NO_REFRESH_PATHS.has(url.pathname)) {
    return globalThis.fetch(request);
  }

  const retry = request.clone(); // 본문이 있는 요청도 다시 보낼 수 있도록 미리 복제한다
  const sentGeneration = refreshGeneration;
  const response = await globalThis.fetch(request);
  if (response.status !== 401) {
    return response;
  }

  const refreshed = refreshGeneration !== sentGeneration || (await refreshSession(url.origin));
  return refreshed ? globalThis.fetch(retry) : response;
}
