#!/usr/bin/env node
/**
 * API 계약 검사 (ADR-009)
 *
 * 백엔드 통합 테스트가 만든 backend/build/openapi/openapi.json 을 정규화(키 정렬)해서
 * 저장소에 커밋된 openapi/openapi.json 과 비교한다.
 *
 *   node scripts/openapi.mjs --check    # 다르면 실패 (CI)
 *   node scripts/openapi.mjs --update   # 커밋할 파일을 갱신
 */
import { existsSync, mkdirSync, readFileSync, writeFileSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const root = resolve(dirname(fileURLToPath(import.meta.url)), "..");
const generated = resolve(root, "backend/build/openapi/openapi.json");
const committed = resolve(root, "openapi/openapi.json");
const mode = process.argv[2];

if (!["--check", "--update"].includes(mode)) {
  console.error("사용법: node scripts/openapi.mjs --check | --update");
  process.exit(2);
}
if (!existsSync(generated)) {
  console.error(`생성된 문서가 없습니다: ${generated}\n먼저 실행: cd backend && ./gradlew integrationTest`);
  process.exit(2);
}

const sortKeys = (v) =>
  Array.isArray(v)
    ? v.map(sortKeys)
    : v && typeof v === "object"
      ? Object.fromEntries(Object.keys(v).sort().map((k) => [k, sortKeys(v[k])]))
      : v;

const normalized = JSON.stringify(sortKeys(JSON.parse(readFileSync(generated, "utf8"))), null, 2) + "\n";

if (mode === "--update") {
  mkdirSync(dirname(committed), { recursive: true });
  writeFileSync(committed, normalized);
  console.log(`갱신: ${committed}`);
  process.exit(0);
}

const current = existsSync(committed) ? readFileSync(committed, "utf8").replace(/\r\n/g, "\n") : "";
if (current !== normalized) {
  console.error(
    "API 계약 불일치: 백엔드 API가 바뀌었는데 openapi/openapi.json 이 갱신되지 않았습니다.\n" +
      "해결: node scripts/openapi.mjs --update && (cd frontend && npm run gen:api) 후 프론트 코드를 맞추고 함께 커밋하세요.",
  );
  process.exit(1);
}
console.log("API 계약 일치");
