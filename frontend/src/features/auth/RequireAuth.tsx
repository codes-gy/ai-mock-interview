"use client";

import { useRouter } from "next/navigation";
import { type ReactNode, useEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import { fetchMe, type Me } from "./session";

type State = { kind: "loading" } | { kind: "ok"; me: Me } | { kind: "error"; message: string };

/**
 * 로그인이 필요한 화면을 감싼다. 로그인하지 않았으면(토큰 갱신까지 실패하면) /login 으로 보낸다.
 * 인증 판단은 서버가 한다: 여기서는 /api/me 응답만 본다. (ADR-002)
 */
export function RequireAuth({ children }: { children: (me: Me) => ReactNode }) {
  const router = useRouter();
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    let active = true;
    fetchMe()
      .then((me) => {
        if (!active) return;
        if (me) setState({ kind: "ok", me });
        else router.replace("/login");
      })
      .catch((e: unknown) => active && setState({ kind: "error", message: toUserMessage(e) }));
    return () => {
      active = false;
    };
  }, [router]);

  if (state.kind === "ok") return <>{children(state.me)}</>;
  if (state.kind === "error") {
    return (
      <p role="alert" className="p-8 text-red-600">
        {state.message}
      </p>
    );
  }
  return <p className="p-8 text-zinc-500">로그인 상태를 확인하고 있습니다…</p>;
}

/** 가입, 로그인 화면에서 이미 로그인했으면 대시보드로 보낸다. 확인하는 동안에도 폼은 보여 준다. */
export function RedirectIfAuthenticated() {
  const router = useRouter();
  useEffect(() => {
    let active = true;
    fetchMe()
      .then((me) => {
        if (active && me) router.replace("/dashboard");
      })
      .catch(() => undefined); // 확인 실패는 무시하고 폼을 그대로 둔다
    return () => {
      active = false;
    };
  }, [router]);
  return null;
}
