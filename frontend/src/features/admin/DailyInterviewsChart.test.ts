import { describe, expect, it } from "vitest";
import { niceMax } from "./DailyInterviewsChart";

describe("일별 면접 그래프의 세로축", () => {
  it("[REQ-ADM-01] 가운데 눈금(최댓값의 절반)이 언제나 정수가 되게 위 끝을 고른다(면접 수는 소수가 없다)", () => {
    for (let v = 0; v <= 1_000; v++) {
      const max = niceMax(v);
      expect(max).toBeGreaterThanOrEqual(v);
      expect(Number.isInteger(max / 2)).toBe(true);
    }
  });

  it("[REQ-ADM-01] 경계 작은 값은 4, 5~9는 짝수로 올리고, 큰 값은 자릿수 단위로 올린다", () => {
    expect(niceMax(0)).toBe(4);
    expect(niceMax(4)).toBe(4);
    expect(niceMax(5)).toBe(6);
    expect(niceMax(7)).toBe(8);
    expect(niceMax(9)).toBe(10);
    expect(niceMax(23)).toBe(30);
    expect(niceMax(150)).toBe(200);
  });
});
