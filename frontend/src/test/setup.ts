import "@testing-library/jest-dom/vitest";
import { cleanup } from "@testing-library/react";
import { afterAll, afterEach, beforeAll } from "vitest";
import { server } from "./msw/server";

// 처리되지 않은 요청은 실패로 본다: 테스트가 모르는 API를 부르면 바로 드러난다.
beforeAll(() => server.listen({ onUnhandledFrame: "error" }));
afterEach(() => {
  server.resetHandlers();
  cleanup();
});
afterAll(() => server.close());

// jsdom에는 ResizeObserver가 없다. SEED 부품(Callout 등)이 크기 변화를 지켜보므로 아무 일도 하지 않는 대역을 둔다.
// 콜백을 부르지 않으므로 크기를 재는 화면(useElementWidth)은 처음 값을 그대로 쓴다
if (typeof globalThis.ResizeObserver === "undefined") {
  globalThis.ResizeObserver = class {
    observe() {}
    unobserve() {}
    disconnect() {}
  };
}
