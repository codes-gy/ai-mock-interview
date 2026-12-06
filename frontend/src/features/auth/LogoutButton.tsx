"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { logout } from "./session";

export function LogoutButton() {
  const router = useRouter();
  const [pending, setPending] = useState(false);

  async function onClick() {
    setPending(true);
    await logout();
    router.replace("/login");
  }

  return (
    <button
      type="button"
      onClick={() => void onClick()}
      disabled={pending}
      className="rounded-xl bg-white font-medium ring-1 ring-zinc-200 hover:bg-zinc-50 dark:bg-zinc-800 dark:ring-zinc-700 dark:hover:bg-zinc-700 px-3 py-1.5 text-sm disabled:opacity-60"
    >
      로그아웃
    </button>
  );
}
