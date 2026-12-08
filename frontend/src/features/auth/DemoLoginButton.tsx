"use client";

import { buttonClass } from "@/lib/ui";
import { useRouter } from "next/navigation";
import { useState } from "react";
import { demoLogin } from "./session";

/**
 * 심사자용 데모 계정으로 한 번에 로그인한다 (REQ-AUTH-05). 데모 계정은 가짜 AI로 동작한다.
 * 첫 화면에서는 큰 주 버튼(primary), 로그인 화면에서는 로그인 버튼 아래의 보조 버튼으로 쓴다.
 */
export function DemoLoginButton({ variant = "secondary", label = "데모 계정으로 바로 시작" }: { variant?: "primary" | "secondary" | "onPrimary"; label?: string }) {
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
            ? buttonClass("primary", "lg", "rounded-2xl shadow-lg shadow-primary/20")
            : variant === "onPrimary"
              ? buttonClass("primary", "lg", "rounded-2xl bg-white/15 ring-1 ring-white/50 hover:bg-white/25")
              : buttonClass("secondary", "md", "text-primary-700 dark:text-primary-300")
        }
      >
        {pending ? "데모 계정으로 들어가는 중…" : label}
      </button>
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
    </div>
  );
}
