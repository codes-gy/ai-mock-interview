// @vitest-environment node
import { readdirSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { expect, it } from "vitest";

/** 커서를 두면 흰 바탕이 되는 입력 칸은 다크 모드 바탕도 정해야 한다. 빠지면 흰 바탕에 흰 글자가 된다 */
it("[TECH] focus:bg-white를 쓰는 곳에는 다크 모드 바탕(dark:focus:bg-*)이 함께 있다", () => {
  const src = join(process.cwd(), "src");
  const missing = readdirSync(src, { recursive: true, encoding: "utf-8" })
    .filter((file) => /\.tsx?$/.test(file) && !/\.test\.tsx?$/.test(file))
    .flatMap((file) =>
      readFileSync(join(src, file), "utf-8")
        .split("\n")
        .flatMap((line, i) => (line.includes("focus:bg-white") && !line.includes("dark:focus:bg-") ? [`${file}:${i + 1}`] : [])),
    );
  expect(missing).toEqual([]);
});
