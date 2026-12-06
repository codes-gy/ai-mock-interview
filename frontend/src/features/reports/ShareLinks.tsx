"use client";

import { useCallback, useEffect, useId, useLayoutEffect, useState } from "react";
import { toUserMessage } from "@/lib/errors";
import {
  createShareLink,
  type CreatedShareLink,
  DEFAULT_SHARE_DAYS,
  listShareLinks,
  revokeShareLink,
  SHARE_PERIODS,
  type ShareLink,
} from "./api";

export const SHARE_MESSAGES = {
  intro: "로그인하지 않은 사람도 링크로 이 리포트를 볼 수 있습니다. 답변 속 개인정보는 가려서 보여 줍니다.",
  onlyOnce: "이 링크는 지금만 볼 수 있습니다. 복사해 두세요.",
  copied: "링크를 복사했습니다.",
  copyFailed: "복사하지 못했습니다. 링크를 직접 선택해 복사해 주세요.",
  empty: "만든 공유 링크가 없습니다.",
} as const;

const STATE_LABEL: Record<ShareLink["state"], string> = { ACTIVE: "열림", EXPIRED: "만료", REVOKED: "취소함" };

function formatTime(iso: string | null | undefined) {
  return iso ? new Date(iso).toLocaleString("ko-KR", { timeZone: "Asia/Seoul" }) : "없음";
}

/** 리포트 공유 링크 관리 (REQ-SHR-01, 03, 04): 만들기, 복사, 취소, 열람 수 */
export function ShareLinks({ interviewId }: { interviewId: number }) {
  const [links, setLinks] = useState<ShareLink[] | null>(null);
  const [days, setDays] = useState<number>(DEFAULT_SHARE_DAYS);
  const [created, setCreated] = useState<CreatedShareLink | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const periodId = useId();
  // 다른 화면에 갔다 오면(Activity) 요청 중 상태와 방금 만든 링크가 남지 않게 한다 (개발 기록 사례 16)
  useLayoutEffect(
    () => () => {
      setPending(false);
      setCreated(null);
      setNotice(null);
    },
    [],
  );

  const load = useCallback(() => {
    listShareLinks(interviewId)
      .then(setLinks)
      .catch((e: unknown) => setError(toUserMessage(e)));
  }, [interviewId]);

  useEffect(() => load(), [load]);

  async function onCreate() {
    setPending(true);
    setError(null);
    setNotice(null);
    try {
      setCreated(await createShareLink(interviewId, days));
      load();
    } catch (e) {
      setError(toUserMessage(e));
    } finally {
      setPending(false);
    }
  }

  async function onCopy(url: string) {
    try {
      await navigator.clipboard.writeText(url);
      setNotice(SHARE_MESSAGES.copied);
    } catch {
      setNotice(SHARE_MESSAGES.copyFailed);
    }
  }

  async function onRevoke(linkId: number) {
    if (!window.confirm("이 공유 링크를 취소할까요? 취소하면 더 열리지 않습니다.")) return;
    setError(null);
    try {
      await revokeShareLink(linkId);
      if (created?.link.id === linkId) setCreated(null);
      load();
    } catch (e) {
      setError(toUserMessage(e));
    }
  }

  const url = created ? `${window.location.origin}${created.path}` : null;
  return (
    <section aria-labelledby={`${periodId}-title`} className="card flex flex-col gap-3 p-5">
      <h2 id={`${periodId}-title`} className="text-lg font-semibold">
        리포트 공유
      </h2>
      <p className="text-sm text-zinc-500">{SHARE_MESSAGES.intro}</p>
      <div className="flex flex-wrap items-end gap-3">
        <div className="flex flex-col gap-1">
          <label htmlFor={periodId} className="text-sm font-medium">
            공유 기간
          </label>
          <select
            id={periodId}
            value={days}
            onChange={(e) => setDays(Number(e.target.value))}
            className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border p-2 text-sm dark:border-zinc-700 dark:bg-zinc-900"
          >
            {SHARE_PERIODS.map((d) => (
              <option key={d} value={d}>
                {d}일
              </option>
            ))}
          </select>
        </div>
        <button
          type="button"
          onClick={onCreate}
          disabled={pending}
          className="rounded-xl bg-primary hover:bg-primary-strong px-3 py-2 text-sm font-semibold text-white disabled:opacity-60"
        >
          {pending ? "만드는 중…" : "공유 링크 만들기"}
        </button>
      </div>

      {url && (
        <div className="flex flex-col gap-2 rounded-xl bg-emerald-50 p-3 text-sm dark:bg-emerald-950">
          <p>{SHARE_MESSAGES.onlyOnce}</p>
          <div className="flex flex-wrap items-center gap-2">
            <input aria-label="새 공유 링크" readOnly value={url} className="min-w-0 flex-1 rounded border border-zinc-300 bg-white p-1.5 dark:border-zinc-700 dark:bg-zinc-900" />
            <button type="button" onClick={() => onCopy(url)} className="rounded-xl bg-white font-medium ring-1 ring-zinc-200 hover:bg-zinc-50 dark:bg-zinc-800 dark:ring-zinc-700 dark:hover:bg-zinc-700 px-3 py-1.5">
              복사
            </button>
          </div>
        </div>
      )}
      {notice && (
        <p role="status" className="text-sm">
          {notice}
        </p>
      )}
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}

      {links !== null &&
        (links.length === 0 ? (
          <p className="text-sm text-zinc-500">{SHARE_MESSAGES.empty}</p>
        ) : (
          <ul aria-label="공유 링크 목록" className="flex flex-col gap-2 text-sm">
            {links.map((l) => (
              <li key={l.id} className="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-zinc-200 p-2 dark:border-zinc-800">
                <span>
                  {STATE_LABEL[l.state]}, {formatTime(l.expiresAt)}까지, 열람 {l.viewCount}회, 마지막 열람 {formatTime(l.lastViewedAt)}
                </span>
                {l.state === "ACTIVE" && (
                  <button type="button" onClick={() => onRevoke(l.id)} className="text-red-600 underline">
                    취소
                  </button>
                )}
              </li>
            ))}
          </ul>
        ))}
    </section>
  );
}
