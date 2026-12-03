import createClient from "openapi-fetch";
import { fetchWithRefresh } from "@/lib/auth-fetch";
import type { components, paths } from "./schema";

/**
 * OpenAPI 문서에서 생성한 타입(schema.d.ts)을 쓰는 API 클라이언트. (ADR-009)
 * 브라우저에서는 같은 출처의 /api/** 로 요청하고 Next.js rewrites가 백엔드로 전달한다.
 * 401을 받으면 토큰을 한 번 갱신하고 다시 보낸다 (lib/auth-fetch.ts).
 */
export const api = createClient<paths>({
  baseUrl: typeof window !== "undefined" ? window.location.origin : (process.env.BACKEND_URL ?? "http://localhost:8080"),
  credentials: "include",
  // 모듈을 불러온 시점이 아니라 호출 시점의 fetch를 쓴다. (테스트의 MSW 가로채기, 계측 도구와 호환)
  fetch: (request) => fetchWithRefresh(request),
});

export type Schemas = components["schemas"];
