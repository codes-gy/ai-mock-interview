"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { type FormEvent, useState } from "react";
import { DemoLoginButton } from "./DemoLoginButton";
import { type AuthOutcome, login, signup } from "./session";
import { validateEmail, validateLoginPassword, validateNewPassword } from "./validation";

type Mode = "signup" | "login";

const COPY = {
  signup: { title: "가입", submit: "가입하기", pending: "가입하는 중…", altText: "이미 계정이 있나요?", altHref: "/login", altLabel: "로그인" },
  login: { title: "로그인", submit: "로그인", pending: "로그인하는 중…", altText: "계정이 없나요?", altHref: "/signup", altLabel: "가입" },
} as const;

export const AFTER_LOGIN_PATH = "/dashboard";

/** 면접관 자리에 놓이는 한마디. 면접 화면과 같은 두 자리 구도를 미리 보여 준다 */
const INTERVIEWER_LINE: Record<Mode, string> = {
  login: "다시 오셨네요. 지난번에 약했던 역량부터 이어서 물어보겠습니다.",
  signup: "자기소개는 잠시 미루죠. 지원하실 공고부터 보여 주세요.",
};

/** 가입, 로그인 폼. 입력 검증(사용자 경험용), 서버 요청, 성공하면 대시보드로 이동. */
export function AuthForm({ mode }: { mode: Mode }) {
  const router = useRouter();
  const copy = COPY[mode];
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [fieldErrors, setFieldErrors] = useState<{ email?: string; password?: string }>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const errors = {
      email: validateEmail(email) ?? undefined,
      password: (mode === "signup" ? validateNewPassword(password) : validateLoginPassword(password)) ?? undefined,
    };
    setFieldErrors(errors);
    setFormError(null);
    if (errors.email || errors.password) return;

    setPending(true);
    const outcome: AuthOutcome = mode === "signup" ? await signup(email, password) : await login(email, password);
    setPending(false);
    if (outcome.ok) {
      router.replace(AFTER_LOGIN_PATH);
    } else {
      setFormError(outcome.message);
    }
  }

  return (
    <div className="grid flex-1 lg:grid-cols-[minmax(0,1fr)_minmax(0,1fr)]">
      <div className="seat hidden flex-col justify-end gap-6 px-10 py-16 lg:flex lg:px-16" aria-hidden="true">
        <p className="interviewer max-w-lg text-[2.2rem] leading-[1.45] text-seat-ink">{INTERVIEWER_LINE[mode]}</p>
        <div className="time-bar seat-time-bar home-time-bar max-w-sm">
          <span />
        </div>
      </div>
      <div className="mx-auto flex w-full max-w-sm flex-col justify-center gap-6 px-5 py-16">
        <h1 className="font-serif text-3xl font-bold tracking-tight">{copy.title}</h1>
        <form noValidate onSubmit={onSubmit} className="flex flex-col gap-4" aria-label={copy.title}>
          <Field
            id="email"
            label="이메일"
            type="email"
            autoComplete="email"
            value={email}
            onChange={setEmail}
            error={fieldErrors.email}
          />
          <Field
            id="password"
            label="비밀번호"
            type="password"
            autoComplete={mode === "signup" ? "new-password" : "current-password"}
            value={password}
            onChange={setPassword}
            error={fieldErrors.password}
            hint={mode === "signup" ? "8자 이상 72자 이하" : undefined}
          />
          {formError && (
            <p role="alert" className="rounded-lg bg-red-50 p-3 text-sm text-red-700 dark:bg-red-950 dark:text-red-300">
              {formError}
            </p>
          )}
          <button
            type="submit"
            disabled={pending}
            className="rounded-lg bg-zinc-900 px-4 py-3 font-semibold text-white hover:bg-emerald-800 disabled:opacity-60 dark:bg-zinc-100 dark:text-zinc-900"
          >
            {pending ? copy.pending : copy.submit}
          </button>
        </form>
        {mode === "login" && <DemoLoginButton />}
        <p className="text-sm text-zinc-600 dark:text-zinc-400">
          {copy.altText}{" "}
          <Link href={copy.altHref} className="font-semibold underline">
            {copy.altLabel}
          </Link>
        </p>
      </div>
    </div>
  );
}

function Field(props: {
  id: string;
  label: string;
  type: string;
  autoComplete: string;
  value: string;
  onChange: (value: string) => void;
  error?: string;
  hint?: string;
}) {
  const describedBy = props.error ? `${props.id}-error` : props.hint ? `${props.id}-hint` : undefined;
  return (
    <div className="flex flex-col gap-1">
      <label htmlFor={props.id} className="text-sm font-medium">
        {props.label}
      </label>
      <input
        id={props.id}
        name={props.id}
        type={props.type}
        autoComplete={props.autoComplete}
        value={props.value}
        onChange={(e) => props.onChange(e.target.value)}
        aria-invalid={props.error ? true : undefined}
        aria-describedby={describedBy}
        className="rounded-lg border border-zinc-300 bg-white px-3 py-2.5 dark:border-zinc-700 dark:bg-zinc-900"
      />
      {props.error ? (
        <p id={`${props.id}-error`} className="text-sm text-red-600">
          {props.error}
        </p>
      ) : (
        props.hint && (
          <p id={`${props.id}-hint`} className="text-xs text-zinc-500">
            {props.hint}
          </p>
        )
      )}
    </div>
  );
}
