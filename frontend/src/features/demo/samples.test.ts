import { readFileSync } from "node:fs";
import path from "node:path";
import { describe, expect, it } from "vitest";
import { SAMPLE_JOB_POSTING } from "./samples";

/** public 폴더의 예시 공고 페이지. 공고 주소 등록(ADR-017)을 시연할 때 이 페이지의 주소를 넣는다 */
const page = readFileSync(path.join(process.cwd(), "public", SAMPLE_JOB_POSTING.pagePath), "utf-8");

describe("예시 공고 페이지", () => {
  it("[REQ-JD-01] 구조화된 공고 정보(JSON-LD JobPosting)의 설명이 예시 공고 본문과 줄마다 같다", () => {
    const doc = new DOMParser().parseFromString(page, "text/html");
    const ld = JSON.parse(doc.querySelector('script[type="application/ld+json"]')!.textContent!);

    expect(ld["@type"]).toBe("JobPosting");
    expect(ld.hiringOrganization.name).toContain("가상");
    const description = new DOMParser().parseFromString(ld.description, "text/html");
    const lines = Array.from(description.querySelectorAll("p"), (p) => p.textContent);
    expect(lines).toEqual(SAMPLE_JOB_POSTING.rawText.split("\n").filter((line) => line.trim() !== ""));
  });

  it("[REQ-JD-01] 사람이 열어 봐도 같은 공고가 보이고, 시연용 가상 공고라고 밝힌다", () => {
    const doc = new DOMParser().parseFromString(page, "text/html");

    expect(doc.querySelector("h1")?.textContent).toBe(SAMPLE_JOB_POSTING.rawText.split("\n")[0]);
    expect(doc.body.textContent).toContain("시연용 예시 공고 (가상 회사)");
    expect(doc.body.textContent).toContain("동시성 문제(재고, 결제 중복)를 다뤄 본 경험");
    expect(doc.querySelector('meta[name="robots"]')?.getAttribute("content")).toBe("noindex");
  });
});
