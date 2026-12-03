import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { describe, expect, it } from "vitest";
import { problem } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { ServerStatus } from "./ServerStatus";

describe("ServerStatus", () => {
  it("[TECH] 확인 중 상태를 보여 준 뒤 서버 버전과 데모 모드를 표시한다", async () => {
    render(<ServerStatus />);

    expect(screen.getByText("서버 상태를 확인하고 있습니다…")).toBeInTheDocument();
    expect(await screen.findByText("서버 연결됨")).toBeInTheDocument();
    expect(screen.getByLabelText("서버 상태")).toHaveTextContent("v0.1.0");
    expect(screen.getByLabelText("서버 상태")).toHaveTextContent("데모 모드 (가짜 AI)");
  });

  it("[TECH] 서버가 오류 코드를 응답하면 코드에 맞는 메시지와 다시 시도 버튼을 보여 준다", async () => {
    server.use(http.get("*/api/system/info", () => problem(503, "LLM_UNAVAILABLE")));

    render(<ServerStatus />);

    expect(await screen.findByRole("alert")).toHaveTextContent("AI 응답이 지연되고 있습니다");
    expect(screen.getByRole("button", { name: "다시 시도" })).toBeInTheDocument();
  });

  it("[TECH] 네트워크 연결이 실패하면 연결 오류 메시지를 보여 준다", async () => {
    server.use(http.get("*/api/system/info", () => HttpResponse.error()));

    render(<ServerStatus />);

    expect(await screen.findByRole("alert")).toHaveTextContent("서버에 연결할 수 없습니다");
  });

  it("[TECH] 다시 시도를 누르면 재요청해서 성공 상태로 바뀐다", async () => {
    let calls = 0;
    server.use(
      http.get("*/api/system/info", () => {
        calls += 1;
        return calls === 1
          ? problem(500, "INTERNAL_ERROR")
          : HttpResponse.json({ version: "0.1.0", llmProvider: "real" });
      }),
    );
    const user = userEvent.setup();

    render(<ServerStatus />);
    await user.click(await screen.findByRole("button", { name: "다시 시도" }));

    expect(await screen.findByText("서버 연결됨")).toBeInTheDocument();
    expect(screen.getByLabelText("서버 상태")).toHaveTextContent("실제 AI");
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
    expect(calls).toBe(2);
  });
});
