import react from "@vitejs/plugin-react";
import tsconfigPaths from "vite-tsconfig-paths";
import { defineConfig } from "vitest/config";

export default defineConfig({
  plugins: [tsconfigPaths(), react()],
  test: {
    environment: "jsdom",
    setupFiles: ["./src/test/setup.ts"],
    // SEED 부품 모듈은 CSS를 직접 불러온다. Node가 아니라 Vite가 처리하게 해야 테스트에서 CSS 불러오기를 건너뛴다
    server: { deps: { inline: [/@seed-design\//] } },
    include: ["src/**/*.test.{ts,tsx}"],
    coverage: {
      provider: "v8",
      include: ["src/**/*.{ts,tsx}"],
      // 생성된 코드, 라우트 레이아웃, 테스트 도구, 복사해 온 SEED 부품(src/seed-design)은 측정에서 제외한다 (docs/03-testing.md 7장)
      exclude: ["src/lib/api/schema.d.ts", "src/seed-design/**", "src/app/**/layout.tsx", "src/test/**", "src/**/*.test.{ts,tsx}"],
      reporter: ["text-summary", "html", "json-summary"],
    },
  },
});
