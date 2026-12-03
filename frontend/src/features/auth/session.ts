import { api, type Schemas } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";

export type Me = Schemas["MeResponse"];

/** 인증 화면 전용 메시지. 공통 메시지(lib/errors)보다 구체적이다. */
export const AUTH_MESSAGES = {
  duplicateEmail: "이미 가입된 이메일입니다.",
  invalidCredentials: "이메일 또는 비밀번호가 올바르지 않습니다.",
  demoUnavailable: "지금은 데모 로그인을 사용할 수 없습니다.",
} as const;

export type AuthOutcome = { ok: true; me: Me } | { ok: false; message: string };

type ErrorBody = { code?: string } | undefined;

function failure(error: unknown, overrides: Partial<Record<string, string>>): AuthOutcome {
  const code = (error as ErrorBody)?.code;
  return { ok: false, message: (code && overrides[code]) || toUserMessage(error) };
}

async function run(call: () => Promise<{ data?: Me; error?: unknown }>, overrides: Partial<Record<string, string>>) {
  try {
    const { data, error } = await call();
    return data ? ({ ok: true, me: data } as const) : failure(error, overrides);
  } catch (e) {
    return failure(e, overrides);
  }
}

export function signup(email: string, password: string): Promise<AuthOutcome> {
  return run(() => api.POST("/api/auth/signup", { body: { email: email.trim(), password } }), {
    DUPLICATE: AUTH_MESSAGES.duplicateEmail,
  });
}

export function login(email: string, password: string): Promise<AuthOutcome> {
  return run(() => api.POST("/api/auth/login", { body: { email: email.trim(), password } }), {
    UNAUTHENTICATED: AUTH_MESSAGES.invalidCredentials,
  });
}

export function demoLogin(): Promise<AuthOutcome> {
  return run(() => api.POST("/api/auth/demo"), { NOT_FOUND: AUTH_MESSAGES.demoUnavailable });
}

export async function logout(): Promise<void> {
  try {
    await api.POST("/api/auth/logout");
  } catch {
    // 네트워크 오류여도 로그인 화면으로 보낸다. 쿠키는 다음 로그인 때 덮어쓴다.
  }
}

/** 로그인 사용자. 로그인하지 않았으면 null, 그 밖의 오류는 예외. */
export async function fetchMe(): Promise<Me | null> {
  const { data, error, response } = await api.GET("/api/me");
  if (data) return data;
  if (response.status === 401) return null;
  throw error;
}
