"use client";

import { useRouter } from "next/navigation";
import { useState } from "react";
import { logout } from "./session";
import { buttonClass } from "@/lib/ui";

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
      className={buttonClass("secondary", "sm")}
    >
      로그아웃
    </button>
  );
}
