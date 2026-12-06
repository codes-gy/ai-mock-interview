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
    <div className="card mx-4 my-10 flex w-auto max-w-md flex-col gap-6 p-7 sm:mx-auto sm:my-20 sm:w-full sm:p-10">
      <div className="flex flex-col gap-2">
        <h1 className="text-2xl font-bold">{copy.title}</h1>
        <p className="text-sm text-zinc-500">{mode === "login" ? "이어서 면접을 연습하세요." : "이메일만 있으면 바로 시작할 수 있습니다."}</p>
      </div>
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
          <p role="alert" className="rounded-xl bg-red-50 p-3 text-sm text-red-700 dark:bg-red-950 dark:text-red-300">
            {formError}
          </p>
        )}
        <button
          type="submit"
          disabled={pending}
          className="rounded-xl bg-primary hover:bg-primary-strong px-4 py-3.5 font-semibold text-white disabled:opacity-60"
        >
          {pending ? copy.pending : copy.submit}
        </button>
      </form>
      {mode === "login" && <DemoLoginButton />}
      <p className="text-sm text-zinc-600 dark:text-zinc-400">
        {copy.altText}{" "}
        <Link href={copy.altHref} className="font-semibold text-primary hover:underline">
          {copy.altLabel}
        </Link>
      </p>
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
      <label htmlFor={props.id} className="text-sm font-semibold text-zinc-700 dark:text-zinc-300">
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
        className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-4 py-3 dark:border-zinc-700 dark:bg-zinc-900"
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
