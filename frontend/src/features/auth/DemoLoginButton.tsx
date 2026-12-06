"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { demoLogin } from "./session";

/**
 * 심사자용 데모 계정으로 한 번에 로그인한다 (REQ-AUTH-05). 데모 계정은 가짜 AI로 동작한다.
 * 첫 화면에서는 큰 주 버튼(primary), 로그인 화면에서는 로그인 버튼 아래의 보조 버튼으로 쓴다.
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
            ? "rounded-2xl bg-primary px-6 py-4 text-[1.05rem] font-bold text-white shadow-lg shadow-primary/20 hover:bg-primary-strong disabled:opacity-60"
            : "rounded-xl bg-primary-soft px-4 py-3 font-semibold text-primary hover:bg-emerald-100 disabled:opacity-60 dark:bg-emerald-950 dark:text-emerald-300"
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
