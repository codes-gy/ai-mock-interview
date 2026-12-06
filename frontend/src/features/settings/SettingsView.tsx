"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useEffect, useId, useRef, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { api } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";

export const SETTINGS_MESSAGES = {
  retention: "올린 이력서의 원본(파일과 원문)은 30일이 지나면 자동으로 지웁니다. 개인정보를 가린 내용과 추출한 경험은 남습니다.",
  dataDeleted: "이력서, 공고, 면접 기록을 모두 지웠습니다. 계정과 이용권은 그대로입니다.",
  demoCannotWithdraw: "데모 계정은 여러 사람이 함께 쓰는 공용 계정이라 탈퇴할 수 없습니다.",
} as const;

/** 서버의 Problem Details detail(진행 중인 면접 안내 등)이 있으면 그대로, 없으면 코드별 공통 메시지 */
function messageOf(error: unknown): string {
  const problem = error as { code?: string; detail?: string } | undefined;
  if ((problem?.code === "INVALID_STATE" || problem?.code === "FORBIDDEN") && problem.detail) return problem.detail;
  return toUserMessage(error);
}

async function call(request: Promise<{ error?: unknown; response: Response }>) {
  const { error, response } = await request;
  if (!response.ok) throw error ?? new Error(`HTTP ${response.status}`);
}

/** 설정 (/settings): 개인정보 보관 안내, 내 데이터 삭제(REQ-RET-03), 회원 탈퇴(REQ-RET-02) */
export function SettingsView() {
  return <RequireAuth>{(me) => <SettingsContent isDemo={me.isDemo} />}</RequireAuth>;
}

type Confirm = "data" | "withdraw" | null;

function SettingsContent({ isDemo }: { isDemo: boolean }) {
  const router = useRouter();
  const [confirm, setConfirm] = useState<Confirm>(null);
  const [busy, setBusy] = useState(false);
  const [done, setDone] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  async function deleteData() {
    setBusy(true);
    setError(null);
    setDone(null);
    try {
      await call(api.DELETE("/api/me/data"));
      setDone(SETTINGS_MESSAGES.dataDeleted);
    } catch (e) {
      setError(messageOf(e));
    } finally {
      setBusy(false);
      setConfirm(null);
    }
  }

  async function withdraw() {
    setBusy(true);
    setError(null);
    try {
      await call(api.DELETE("/api/me"));
      router.replace("/login");
    } catch (e) {
      setError(messageOf(e));
      setBusy(false);
      setConfirm(null);
    }
  }

  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-1">
        <Link href="/dashboard" className="w-fit text-sm font-medium text-zinc-500 hover:text-zinc-900 dark:hover:text-zinc-100">
          대시보드
        </Link>
        <h1 className="text-2xl font-bold">설정</h1>
      </header>

      <section aria-labelledby="privacy-title" className="card flex flex-col gap-2 p-5">
        <h2 id="privacy-title" className="font-semibold">
          개인정보 보관
        </h2>
        <p className="text-sm text-zinc-600 dark:text-zinc-400">{SETTINGS_MESSAGES.retention}</p>
      </section>

      <section aria-labelledby="data-title" className="card flex flex-col gap-3 p-5">
        <h2 id="data-title" className="font-semibold">
          내 데이터 삭제
        </h2>
        <p className="text-sm text-zinc-600 dark:text-zinc-400">
          이력서, 공고, 면접 기록(답변과 리포트 포함)을 모두 지웁니다. 계정과 이용권은 남습니다. 하나씩 지우려면 각 화면의 삭제를 쓰세요.
        </p>
        <button
          type="button"
          onClick={() => setConfirm("data")}
          disabled={busy}
          className="self-start rounded-lg border border-red-300 px-3 py-1.5 text-sm font-semibold text-red-700 disabled:opacity-60 dark:border-red-800 dark:text-red-300"
        >
          내 데이터 삭제
        </button>
        {done && (
          <p role="status" className="text-sm text-emerald-700">
            {done}
          </p>
        )}
      </section>

      <section aria-labelledby="withdraw-title" className="flex flex-col gap-3 rounded-xl border border-red-200 p-4 dark:border-red-900">
        <h2 id="withdraw-title" className="font-semibold">
          회원 탈퇴
        </h2>
        {isDemo ? (
          <p className="text-sm text-zinc-600 dark:text-zinc-400">{SETTINGS_MESSAGES.demoCannotWithdraw}</p>
        ) : (
          <>
            <p className="text-sm text-zinc-600 dark:text-zinc-400">탈퇴하면 계정과 모든 데이터를 바로 지우며 되돌릴 수 없습니다.</p>
            <button
              type="button"
              onClick={() => setConfirm("withdraw")}
              disabled={busy}
              className="self-start rounded-xl bg-red-700 px-3 py-1.5 text-sm font-semibold text-white disabled:opacity-60"
            >
              회원 탈퇴
            </button>
          </>
        )}
      </section>

      {error && (
        <p role="alert" className="rounded-xl bg-red-50 p-3 text-sm text-red-700 dark:bg-red-950 dark:text-red-300">
          {error}
        </p>
      )}

      {confirm === "data" && (
        <ConfirmDialog
          title="내 데이터를 모두 지울까요?"
          body="이력서, 공고, 면접 기록을 모두 지웁니다. 지운 데이터는 되돌릴 수 없습니다."
          confirmLabel="지우기"
          busy={busy}
          onConfirm={() => void deleteData()}
          onCancel={() => setConfirm(null)}
        />
      )}
      {confirm === "withdraw" && (
        <ConfirmDialog
          title="정말 탈퇴할까요?"
          body="계정, 이력서, 공고, 면접 기록, 리포트를 모두 바로 지웁니다. 이용권 내역은 개인을 알 수 없게 바꿔 남깁니다. 되돌릴 수 없습니다."
          confirmLabel="탈퇴하기"
          busy={busy}
          onConfirm={() => void withdraw()}
          onCancel={() => setConfirm(null)}
        />
      )}
    </main>
  );
}

/** 되돌릴 수 없는 작업의 확인 대화상자. 열리면 취소 버튼에 초점을 두고 Esc로 닫는다 */
function ConfirmDialog(props: {
  title: string;
  body: string;
  confirmLabel: string;
  busy: boolean;
  onConfirm: () => void;
  onCancel: () => void;
}) {
  const titleId = useId();
  const cancelRef = useRef<HTMLButtonElement>(null);
  const { onCancel } = props;

  useEffect(() => {
    cancelRef.current?.focus();
    const onKey = (e: KeyboardEvent) => e.key === "Escape" && onCancel();
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onCancel]);

  return (
    <div className="fixed inset-0 z-10 flex items-center justify-center bg-black/40 px-4">
      <div
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        className="flex w-full max-w-md flex-col gap-4 rounded-xl bg-white p-5 dark:bg-zinc-900"
      >
        <h2 id={titleId} className="text-lg font-semibold">
          {props.title}
        </h2>
        <p className="text-sm text-zinc-600 dark:text-zinc-400">{props.body}</p>
        <div className="flex justify-end gap-2">
          <button
            ref={cancelRef}
            type="button"
            onClick={props.onCancel}
            disabled={props.busy}
            className="rounded-xl bg-white font-medium ring-1 ring-zinc-200 hover:bg-zinc-50 dark:bg-zinc-800 dark:ring-zinc-700 dark:hover:bg-zinc-700 px-3 py-1.5 text-sm"
          >
            취소
          </button>
          <button
            type="button"
            onClick={props.onConfirm}
            disabled={props.busy}
            className="rounded-xl bg-red-700 px-3 py-1.5 text-sm font-semibold text-white disabled:opacity-60"
          >
            {props.confirmLabel}
          </button>
        </div>
      </div>
    </div>
  );
}
