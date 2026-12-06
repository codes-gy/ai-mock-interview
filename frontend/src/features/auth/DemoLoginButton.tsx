"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { demoLogin } from "./session";

/**
 * 심사자용 데모 계정으로 한 번에 로그인한다 (REQ-AUTH-05). 데모 계정은 가짜 AI로 동작한다.
 * 첫 화면에서는 주 버튼(primary), 로그인 화면에서는 로그인 버튼 아래의 보조 버튼으로 쓴다.
 */
export function DemoLoginButton({ variant = "secondary" }: { variant?: "primary" | "secondary" }) {
  const router = useRouter();
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function onClick() {
    setPending(true);
    setError(null);
    const outcome = await demoLogin();
    setPending(false);
    if (outcome.ok) {
      router.replace("/dashboard");
    } else {
      setError(outcome.message);
    }
  }

  return (
    <div className="flex flex-col gap-2">
      <button
        type="button"
        onClick={() => void onClick()}
        disabled={pending}
        className={
          variant === "primary"
            ? "rounded-lg bg-zinc-900 px-4 py-3 font-semibold text-white hover:bg-emerald-800 disabled:opacity-60 dark:bg-zinc-100 dark:text-zinc-900 dark:hover:bg-white"
            : "rounded-lg border border-zinc-900 px-4 py-2.5 font-semibold text-zinc-900 hover:bg-emerald-50 disabled:opacity-60 dark:border-zinc-300 dark:text-zinc-100 dark:hover:bg-zinc-900"
        }
      >
        {pending ? "데모 계정으로 들어가는 중…" : "데모 계정으로 바로 시작"}
      </button>
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
    </div>
  );
}
