import { defineConfig, globalIgnores } from "eslint/config";
import nextVitals from "eslint-config-next/core-web-vitals";
import nextTs from "eslint-config-next/typescript";

const eslintConfig = defineConfig([
  ...nextVitals,
  ...nextTs,
  // Override default ignores of eslint-config-next.
  globalIgnores([
    // Default ignores of eslint-config-next:
    ".next/**",
    ".next-local/**",
    "out/**",
    "build/**",
    "next-env.d.ts",
    // 생성물
    "coverage/**",
    "src/lib/api/schema.d.ts",
    // SEED 디자인 시스템 CLI가 복사한 부품 원본(Apache-2.0, 고치지 않고 받은 그대로 둔다)
    "src/seed-design/**",
  ]),
]);

export default eslintConfig;
