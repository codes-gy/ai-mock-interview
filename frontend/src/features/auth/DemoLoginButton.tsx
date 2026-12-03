"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { demoLogin } from "./session";

/** 심사자용 데모 계정으로 한 번에 로그인한다 (REQ-AUTH-05). 데모 계정은 가짜 AI로 동작한다. */
export function DemoLoginButton() {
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
        className="rounded-lg border border-emerald-600 px-4 py-2.5 font-semibold text-emerald-700 hover:bg-emerald-50 disabled:opacity-60 dark:text-emerald-400 dark:hover:bg-emerald-950"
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
