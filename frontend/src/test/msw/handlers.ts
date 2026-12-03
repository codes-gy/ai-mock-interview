import { http, HttpResponse } from "msw";

/** 기본(정상) 응답. 테스트에서 server.use(...)로 오류 응답을 덮어쓴다. */
export const handlers = [
  http.get("*/api/system/info", () => HttpResponse.json({ version: "0.1.0", llmProvider: "fake" })),
];

/** Problem Details 오류 응답을 만든다. */
export function problem(status: number, code: string, detail = "") {
  return HttpResponse.json(
    { type: `https://mock-interview/errors/${code.toLowerCase()}`, title: code, status, code, detail },
    { status, headers: { "Content-Type": "application/problem+json" } },
  );
}
