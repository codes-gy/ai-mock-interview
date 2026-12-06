import { render, screen, within } from "@testing-library/react";
import { describe, expect, it, vi } from "vitest";
import { Landing } from "./Landing";

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push: vi.fn() }) }));

describe("랜딩 페이지", () => {
  it("[TECH] 서비스 이름 제목은 하나이고, 진행 순서, 기능, 자주 묻는 질문, 시작 버튼을 차례로 보여 준다", () => {
    render(<Landing />);

    const h1 = screen.getAllByRole("heading", { level: 1 });
    expect(h1).toHaveLength(1);
    expect(h1[0]).toHaveTextContent("AI 모의면접");
    // E2E가 "AI 모의면접" 제목을 하나만 찾으므로 다른 제목에는 서비스 이름을 쓰지 않는다
    expect(screen.getAllByRole("heading", { name: /AI 모의면접/ })).toHaveLength(1);

    const steps = within(screen.getByRole("region", { name: "세 단계면 끝납니다" })).getAllByRole("listitem");
    expect(steps.map((s) => within(s).getByRole("heading").textContent)).toEqual(["공고 붙여 넣기", "면접 보기", "리포트 받기"]);
    expect(within(screen.getByRole("region", { name: "실제 면접처럼, 끝까지 파고듭니다" })).getAllByRole("article")).toHaveLength(4);
    expect(within(screen.getByRole("region", { name: "자주 묻는 질문" })).getAllByRole("group").length).toBeGreaterThanOrEqual(4);

    expect(screen.getByRole("button", { name: "데모 계정으로 바로 시작" })).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "데모 계정으로 둘러보기" })).toBeInTheDocument();
    expect(screen.getByRole("link", { name: "가입하고 시작하기" })).toHaveAttribute("href", "/signup");
  });

  it("[TECH] 규칙 숫자는 백엔드 정책 값과 같다 (꼬리 질문 2회, 180초, 무료 이용권 3개, 원본 30일)", () => {
    render(<Landing />);
    const facts = screen.getByRole("region", { name: "면접 규칙" });
    for (const text of ["최대 2회", "180초", "3개", "30일"]) expect(facts).toHaveTextContent(text);
  });
});
