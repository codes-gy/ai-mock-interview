import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import { InjectionWarning } from "./InjectionWarning";

describe("InjectionWarning", () => {
  it("[REQ-INJ-02] 무력화한 문장이 있으면 출처와 문장 수를 경고로 보여 준다", () => {
    render(<InjectionWarning source="이력서" warning={{ blockedCount: 2 }} />);

    const warning = screen.getByRole("status", { name: "인젝션 경고" });
    expect(warning).toHaveTextContent("AI에게 내리는 지시처럼 보이는 문장을 찾았습니다");
    expect(warning).toHaveTextContent("이력서에서 2개 문장을 AI 분석에서 제외했습니다.");
    expect(warning).toHaveTextContent("질문 생성과 채점은 나머지 내용으로 정상 진행됩니다.");
  });

  it("[REQ-INJ-02] 공고 화면에서도 같은 경고를 쓴다", () => {
    render(<InjectionWarning source="공고" warning={{ blockedCount: 1 }} />);

    expect(screen.getByRole("status", { name: "인젝션 경고" })).toHaveTextContent(
      "공고에서 1개 문장을 AI 분석에서 제외했습니다.",
    );
  });

  it("[REQ-INJ-02] 탐지된 문장이 없으면 아무것도 보여 주지 않는다", () => {
    const { container } = render(<InjectionWarning source="공고" warning={{ blockedCount: 0 }} />);

    expect(screen.queryByRole("status")).not.toBeInTheDocument();
    expect(container).toBeEmptyDOMElement();
  });

  it("[REQ-INJ-02] 경고 정보가 없거나 문장 수가 잘못된 값이면 보여 주지 않는다", () => {
    const { rerender, container } = render(<InjectionWarning source="이력서" warning={null} />);
    expect(container).toBeEmptyDOMElement();

    rerender(<InjectionWarning source="이력서" />);
    expect(container).toBeEmptyDOMElement();

    rerender(<InjectionWarning source="이력서" warning={{ blockedCount: -1 }} />);
    expect(container).toBeEmptyDOMElement();

    rerender(<InjectionWarning source="이력서" warning={{ blockedCount: Number.NaN }} />);
    expect(container).toBeEmptyDOMElement();
  });
});
