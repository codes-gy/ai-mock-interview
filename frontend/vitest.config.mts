import react from "@vitejs/plugin-react";
import tsconfigPaths from "vite-tsconfig-paths";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [tsconfigPaths(), react()],
  test: {
    environment: "jsdom",
    setupFiles: ["./src/test/setup.ts"],
    include: ["src/**/*.test.{ts,tsx}"],
    coverage: {
      provider: "v8",
      include: ["src/**/*.{ts,tsx}"],
      // 생성된 코드, 라우트 레이아웃, 테스트 도구는 측정에서 제외한다 (docs/03-testing.md 7장)
      exclude: ["src/lib/api/schema.d.ts", "src/app/**/layout.tsx", "src/test/**", "src/**/*.test.{ts,tsx}"],
      reporter: ["text-summary", "html", "json-summary"],
    },
  },
});
