"use client";

import { type FormEvent, useCallback, useEffect, useId, useRef, useState } from "react";
import { api, type Schemas } from "@/lib/api/client";
import { toUserMessage } from "@/lib/errors";

type FoundUser = Schemas["AdminCreditUserView"];
type Adjustment = Schemas["AdminAdjustmentView"];
type Action = "GRANT" | "REVOKE";

/** 서버 정책 값과 같다 (app.credit.admin-adjust-max, admin-reason-max-length). 판단은 서버가 다시 한다 */
export const ADMIN_CREDIT_MAX = 100;
export const ADMIN_REASON_MAX = 200;

export const ADMIN_CREDIT_MESSAGES = {
  amountRange: `수량은 1개부터 ${ADMIN_CREDIT_MAX}개까지입니다.`,
  reasonRequired: "사유를 입력해 주세요.",
  reasonTooLong: `사유는 ${ADMIN_REASON_MAX}자 이하로 써 주세요.`,
  noRecent: "아직 운영자가 처리한 이용권이 없습니다.",
} as const;

const ACTION_LABEL: Record<Action, string> = { GRANT: "부여", REVOKE: "회수" };
const timeFormat = new Intl.DateTimeFormat("ko-KR", { dateStyle: "short", timeStyle: "short", timeZone: "Asia/Seoul" });

function messageOf(error: unknown): string {
  const problem = error as { code?: string; detail?: string } | undefined;
  if (problem?.detail && ["NOT_FOUND", "INVALID_STATE", "DUPLICATE", "VALIDATION_FAILED"].includes(problem.code ?? "")) return problem.detail;
  return toUserMessage(error);
}

function newKey(): string {
  return globalThis.crypto?.randomUUID?.() ?? `${Date.now()}-${Math.random().toString(36).slice(2)}`;
}

/**
 * 운영자의 이용권 부여와 회수 (Issue #83, REQ-CRD-06, 07). 운영 대시보드(/admin) 안에 있다.
 * 이메일로 사용자를 찾아 현재 잔액을 보고, 수량과 사유를 적어 부여하거나 회수한다. 같은 내용을 다시 보내면 같은 멱등 키를 써서
 * 서버가 한 번만 반영한다. 화면에는 이메일 대신 사용자 번호만 보인다.
 */
export function AdminCredits() {
  const [email, setEmail] = useState("");
  const [found, setFound] = useState<{ email: string; user: FoundUser } | null>(null);
  const [lookupError, setLookupError] = useState<string | null>(null);
  const [recent, setRecent] = useState<Adjustment[] | null>(null);
  const ids = { email: useId() };

  const loadRecent = useCallback(() => {
    api.GET("/api/admin/credits/adjustments", { params: { query: { limit: 20 } } }).then(({ data }) => data && setRecent(data));
  }, []);

  useEffect(() => loadRecent(), [loadRecent]);

  async function onLookup(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setLookupError(null);
    setFound(null);
    const target = email.trim();
    const { data, error } = await api.GET("/api/admin/credits/users", { params: { query: { email: target } } });
    if (data) setFound({ email: target, user: data });
    else setLookupError(messageOf(error));
  }

  return (
    <section aria-labelledby="admin-credits-title" className="card flex flex-col gap-4 p-5">
      <h2 id="admin-credits-title" className="text-lg font-semibold">
        이용권 관리
      </h2>
      <form onSubmit={onLookup} className="flex flex-wrap items-end gap-2">
        <div className="flex flex-col gap-1">
          <label htmlFor={ids.email} className="text-sm font-medium">
            사용자 이메일
          </label>
          <input
            id={ids.email}
            type="email"
            required
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-3 py-1.5 dark:border-zinc-700 dark:bg-zinc-900"
          />
        </div>
        <button type="submit" className="rounded-xl bg-white font-medium ring-1 ring-zinc-200 hover:bg-zinc-50 dark:bg-zinc-800 dark:ring-zinc-700 dark:hover:bg-zinc-700 px-3 py-1.5 text-sm">
          찾기
        </button>
      </form>
      {lookupError && (
        <p role="alert" className="text-sm text-red-600">
          {lookupError}
        </p>
      )}
      {found && (
        <AdjustForm
          key={found.user.userId}
          email={found.email}
          user={found.user}
          onDone={(balance) => {
            setFound({ ...found, user: { ...found.user, balance } });
            loadRecent();
          }}
        />
      )}
      <RecentTable recent={recent} />
    </section>
  );
}

function AdjustForm({ email, user, onDone }: { email: string; user: FoundUser; onDone: (balance: number) => void }) {
  const [action, setAction] = useState<Action>("GRANT");
  const [amount, setAmount] = useState("1");
  const [reason, setReason] = useState("");
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [done, setDone] = useState<string | null>(null);
  // 같은 내용을 다시 보내면 같은 키를 쓴다(응답을 못 받고 다시 누른 경우). 내용이 바뀌거나 처리되면 새 키
  const attempt = useRef<{ signature: string; key: string } | null>(null);
  const ids = { action: useId(), amount: useId(), reason: useId() };

  async function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (pending) return;
    setError(null);
    setDone(null);
    const size = Number(amount);
    if (!Number.isInteger(size) || size < 1 || size > ADMIN_CREDIT_MAX) return setError(ADMIN_CREDIT_MESSAGES.amountRange);
    if (!reason.trim()) return setError(ADMIN_CREDIT_MESSAGES.reasonRequired);
    if (reason.trim().length > ADMIN_REASON_MAX) return setError(ADMIN_CREDIT_MESSAGES.reasonTooLong);

    const body = { email, action, amount: size, reason: reason.trim() };
    const signature = JSON.stringify(body);
    if (attempt.current?.signature !== signature) attempt.current = { signature, key: newKey() };
    setPending(true);
    const { data, error: failure } = await api.POST("/api/admin/credits/adjustments", {
      params: { header: { "Idempotency-Key": attempt.current.key } },
      body,
    });
    setPending(false);
    if (!data) return setError(messageOf(failure));
    attempt.current = null;
    setReason("");
    setDone(`${data.amount}개를 ${ACTION_LABEL[data.action as Action]}했습니다. 현재 잔액 ${data.balance}개`);
    onDone(data.balance);
  }

  return (
    <div className="flex flex-col gap-3">
      <section aria-label="찾은 사용자" className="flex flex-wrap gap-4 text-sm">
        <span>사용자 #{user.userId}</span>
        {user.demo && <span className="rounded bg-amber-100 px-2 text-amber-900">공용 데모 계정</span>}
        <span>
          현재 잔액 <span className="font-semibold">{user.balance}개</span>
        </span>
      </section>
      <form onSubmit={onSubmit} noValidate className="flex flex-col gap-2">
        <div className="flex flex-wrap gap-3">
          <div className="flex flex-col gap-1">
            <label htmlFor={ids.action} className="text-sm font-medium">
              처리
            </label>
            <select
              id={ids.action}
              value={action}
              onChange={(e) => setAction(e.target.value as Action)}
              className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border px-2 py-1.5 dark:border-zinc-700 dark:bg-zinc-900"
            >
              <option value="GRANT">부여</option>
              <option value="REVOKE">회수</option>
            </select>
          </div>
          <div className="flex flex-col gap-1">
            <label htmlFor={ids.amount} className="text-sm font-medium">
              수량
            </label>
            <input
              id={ids.amount}
              type="number"
              min={1}
              max={ADMIN_CREDIT_MAX}
              value={amount}
              onChange={(e) => setAmount(e.target.value)}
              className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 w-24 border px-2 py-1.5 dark:border-zinc-700 dark:bg-zinc-900"
            />
          </div>
        </div>
        <label htmlFor={ids.reason} className="text-sm font-medium">
          사유
        </label>
        <textarea
          id={ids.reason}
          rows={2}
          maxLength={ADMIN_REASON_MAX}
          value={reason}
          onChange={(e) => setReason(e.target.value)}
          className="rounded-xl border-zinc-200 bg-zinc-50 focus:border-primary focus:bg-white focus:outline-none dark:focus:bg-zinc-900 border p-2 dark:border-zinc-700 dark:bg-zinc-900"
        />
        <p className="text-xs text-zinc-500">사유는 사용자의 이용권 내역에도 보입니다. 연락처 같은 개인정보는 가려서 저장합니다.</p>
        {error && (
          <p role="alert" className="text-sm text-red-600">
            {error}
          </p>
        )}
        {done && (
          <p role="status" className="text-sm text-emerald-700">
            {done}
          </p>
        )}
        <button
          type="submit"
          disabled={pending}
          className="rounded-xl bg-primary hover:bg-primary-strong self-start px-3 py-1.5 text-sm font-semibold text-white disabled:opacity-60"
        >
          {pending ? "처리하는 중…" : `${ACTION_LABEL[action]}하기`}
        </button>
      </form>
    </div>
  );
}

function RecentTable({ recent }: { recent: Adjustment[] | null }) {
  if (recent === null) return null;
  if (recent.length === 0) return <p className="text-sm text-zinc-500">{ADMIN_CREDIT_MESSAGES.noRecent}</p>;
  return (
    <table aria-label="최근 이용권 처리" className="w-full text-left text-sm">
      <thead className="text-zinc-500">
        <tr>
          <th className="py-1 font-medium">시각</th>
          <th className="py-1 font-medium">처리</th>
          <th className="py-1 font-medium">사용자</th>
          <th className="py-1 text-right font-medium">수량</th>
          <th className="py-1 font-medium">사유</th>
          <th className="py-1 font-medium">운영자</th>
        </tr>
      </thead>
      <tbody>
        {recent.map((r) => (
          <tr key={r.id} className="border-t border-zinc-200 dark:border-zinc-800">
            <td className="py-1">{timeFormat.format(new Date(r.createdAt))}</td>
            <td className="py-1">{ACTION_LABEL[r.action as Action]}</td>
            <td className="py-1">{r.userId == null ? "탈퇴" : `#${r.userId}`}</td>
            <td className={`py-1 text-right font-semibold ${r.action === "REVOKE" ? "text-red-600" : "text-emerald-700"}`}>
              {r.action === "REVOKE" ? `-${r.amount}` : `+${r.amount}`}
            </td>
            <td className="py-1">{r.reason}</td>
            <td className="py-1">#{r.adminId}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}
