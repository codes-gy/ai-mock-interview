import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeEach, describe, expect, it, vi } from "vitest";
import { problem, TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import { AuthForm } from "./AuthForm";
import { AUTH_MESSAGES } from "./session";
import { VALIDATION_MESSAGES } from "./validation";

const router = { replace: vi.fn(), push: vi.fn() };
vi.mock("next/navigation", () => ({ useRouter: () => router }));

beforeEach(() => {
  router.replace.mockReset();
  router.push.mockReset();
});

async function fill(email: string, password: string) {
  const user = userEvent.setup();
  if (email) await user.type(screen.getByLabelText("이메일"), email);
  if (password) await user.type(screen.getByLabelText("비밀번호"), password);
  return user;
}

describe("가입 화면", () => {
  it("[REQ-AUTH-01] 가입에 성공하면 대시보드로 이동한다", async () => {
    let body: unknown;
    server.use(
      http.post("*/api/auth/signup", async ({ request }) => {
        body = await request.json();
        return HttpResponse.json(TEST_ME, { status: 201 });
      }),
    );
    render(<AuthForm mode="signup" />);

    const user = await fill("user@example.com", "password-1234");
    await user.click(screen.getByRole("button", { name: "가입하기" }));

    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/dashboard"));
    expect(body).toEqual({ email: "user@example.com", password: "password-1234" });
  });

  it("[REQ-AUTH-01] 비밀번호 7자는 서버에 보내지 않고 화면에서 안내한다", async () => {
    let requested = false;
    server.use(http.post("*/api/auth/signup", () => ((requested = true), HttpResponse.json(TEST_ME))));
    render(<AuthForm mode="signup" />);

    const user = await fill("user@example.com", "a".repeat(7));
    await user.click(screen.getByRole("button", { name: "가입하기" }));

    expect(await screen.findByText(VALIDATION_MESSAGES.passwordLength)).toBeInTheDocument();
    expect(screen.getByLabelText("비밀번호")).toHaveAttribute("aria-invalid", "true");
    expect(requested).toBe(false);
  });

  it("[REQ-AUTH-01] 잘못된 이메일 형식은 화면에서 안내한다", async () => {
    render(<AuthForm mode="signup" />);

    const user = await fill("not-an-email", "password-1234");
    await user.click(screen.getByRole("button", { name: "가입하기" }));

    expect(await screen.findByText(VALIDATION_MESSAGES.emailFormat)).toBeInTheDocument();
  });

  it("[REQ-AUTH-01] 중복 이메일(409)이면 이미 가입된 이메일이라고 알려 준다", async () => {
    server.use(http.post("*/api/auth/signup", () => problem(409, "DUPLICATE")));
    render(<AuthForm mode="signup" />);

    const user = await fill("dup@example.com", "password-1234");
    await user.click(screen.getByRole("button", { name: "가입하기" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(AUTH_MESSAGES.duplicateEmail);
    expect(router.replace).not.toHaveBeenCalled();
  });

  it("[REQ-AUTH-01] 서버 검증 실패(400)면 입력을 다시 확인하라고 알려 준다", async () => {
    server.use(http.post("*/api/auth/signup", () => problem(400, "VALIDATION_FAILED")));
    render(<AuthForm mode="signup" />);

    const user = await fill("user@example.com", "password-1234");
    await user.click(screen.getByRole("button", { name: "가입하기" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("입력한 내용을 다시 확인해 주세요.");
  });

  it("[TECH] 네트워크 오류면 연결 오류 메시지를 보여 준다", async () => {
    server.use(http.post("*/api/auth/signup", () => HttpResponse.error()));
    render(<AuthForm mode="signup" />);

    const user = await fill("user@example.com", "password-1234");
    await user.click(screen.getByRole("button", { name: "가입하기" }));

    expect(await screen.findByRole("alert")).toHaveTextContent("서버에 연결할 수 없습니다");
  });
});

describe("로그인 화면", () => {
  it("[REQ-AUTH-02] 로그인에 성공하면 대시보드로 이동한다", async () => {
    server.use(http.post("*/api/auth/login", () => HttpResponse.json(TEST_ME)));
    render(<AuthForm mode="login" />);

    const user = await fill("user@example.com", "password-1234");
    await user.click(screen.getByRole("button", { name: "로그인" }));

    await vi.waitFor(() => expect(router.replace).toHaveBeenCalledWith("/dashboard"));
  });

  it("[REQ-AUTH-06] 시도가 너무 많으면(429) 언제 다시 할 수 있는지 알려 준다", async () => {
    const detail = "로그인 시도가 너무 많습니다. 15분 뒤에 다시 시도해 주세요";
    server.use(http.post("*/api/auth/login", () => problem(429, "RATE_LIMITED", detail)));
    render(<AuthForm mode="login" />);

    const user = await fill("user@example.com", "wrong-password");
    await user.click(screen.getByRole("button", { name: "로그인" }));

    expect(await screen.findByRole("alert")).toHaveTextContent(detail);
  });

  it("[REQ-AUTH-02] 틀린 비밀번호(401)면 계정 존재 여부를 드러내지 않는 메시지를 보여 준다", async () => {
    server.use(http.post("*/api/auth/login", () => problem(401, "UNAUTHENTICATED")));
    render(<AuthForm mode="login" />);

    const user = await fill("user@example.com", "wrong-password");
    await user.click(screen.getByRole("button", { name: "로그인" }));

    const alert = await screen.findByRole("alert");
    expect(alert).toHaveTextContent(AUTH_MESSAGES.invalidCredentials);
    expect(alert).not.toHaveTextContent("가입");
    expect(router.replace).not.toHaveBeenCalled();
  });

  it("[REQ-AUTH-02] 로그인 화면은 비밀번호 길이 규칙을 검사하지 않는다", async () => {
    let requested = false;
    server.use(http.post("*/api/auth/login", () => ((requested = true), problem(401, "UNAUTHENTICATED"))));
    render(<AuthForm mode="login" />);

    const user = await fill("user@example.com", "short");
    await user.click(screen.getByRole("button", { name: "로그인" }));

    await screen.findByRole("alert");
    expect(requested).toBe(true);
  });

  it("[REQ-AUTH-05] 로그인 화면에 데모 로그인 버튼이 있다", () => {
    render(<AuthForm mode="login" />);
    expect(screen.getByRole("button", { name: "데모 계정으로 바로 시작" })).toBeInTheDocument();
  });

  it("[TECH] 가입 화면에는 데모 버튼 대신 로그인 링크가 있다", () => {
    render(<AuthForm mode="signup" />);
    expect(screen.queryByRole("button", { name: "데모 계정으로 바로 시작" })).not.toBeInTheDocument();
    expect(screen.getByRole("link", { name: "로그인" })).toHaveAttribute("href", "/login");
  });
});
