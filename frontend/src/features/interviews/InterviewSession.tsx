"use client";

import Link from "next/link";
import { useParams } from "next/navigation";
import { type FormEvent, useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { toUserMessage } from "@/lib/errors";
import { abandonInterview, ANSWER_MAX_LENGTH, countChars, type CurrentQuestion, type InterviewView, submitAnswer } from "./api";
import { useInterview } from "./useInterview";
import { useQuestionStream } from "./useQuestionStream";
import { useReadAloud, useVoiceAnswer, VOICE_MESSAGES } from "./voice/voice";

/** 질문 출처 표시 (REQ-RES-04). 공고 기반(JD)은 따로 표시하지 않는다 */
const SOURCE_LABEL: Record<string, string | undefined> = { RESUME: "이력서 경험", GAP: "부족 역량" };

export const SESSION_MESSAGES = {
  notFound: "면접을 찾을 수 없습니다.",
  generatingQuestions: "공고를 바탕으로 질문을 만들고 있습니다. 잠시만 기다려 주세요.",
  generatingFollowUp: "답변을 바탕으로 꼬리 질문을 만들고 있습니다.",
  timeOver: "제한 시간이 지났습니다. 지금 제출해도 저장되지만 시간 초과로 기록됩니다.",
  tooLong: `답변은 ${ANSWER_MAX_LENGTH.toLocaleString("ko-KR")}자 이하로 써 주세요.`,
  completed: "면접이 끝났습니다. 수고하셨습니다. 답변을 바탕으로 평가를 준비합니다.",
  failed: "질문을 만들지 못해 면접을 진행할 수 없습니다.",
  abandoned: "면접을 포기했습니다.",
  expired: "24시간 동안 활동이 없어 면접이 만료되었습니다.",
  refunded: "사용한 이용권 1개를 돌려드렸습니다.",
  notRefunded: "답변한 내용이 있어 이용권은 돌려드리지 않습니다.",
} as const;

/** /interviews/[id] 경로에서 id를 읽는다 */
export function InterviewSessionRoute() {
  const params = useParams<{ id: string }>();
  const id = Number(params.id);
  if (!Number.isInteger(id) || id <= 0) {
    return (
      <p role="alert" className="p-8 text-red-600">
        {SESSION_MESSAGES.notFound}
      </p>
    );
  }
  return <InterviewSession id={id} />;
}

/** 면접 진행 화면 (REQ-ITV-02~07): 질문, 남은 시간, 답변 입력, 꼬리 질문, 이어하기, 종료 안내 */
export function InterviewSession({ id }: { id: number }) {
  return <RequireAuth>{() => <SessionContent id={id} />}</RequireAuth>;
}

function SessionContent({ id }: { id: number }) {
  const { state, setInterview } = useInterview(id);
  const live = state.kind === "ok" && state.interview.status === "IN_PROGRESS";
  const shownId = state.kind === "ok" ? (state.interview.currentQuestion?.id ?? null) : null;
  const questionStream = useQuestionStream(id, live, shownId);
  const answering = state.kind === "ok" && state.interview.step === "ANSWERING" ? state.interview.currentQuestion : null;
  const readAloud = useReadAloud(answering?.id ?? null, answering?.text ?? null);

  if (state.kind === "loading") return <p className="p-8 text-zinc-500">면접을 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    return (
      <main className="mx-auto flex w-full max-w-3xl flex-col gap-4 px-4 py-12">
        <p role="alert" className="text-red-600">
          {state.notFound ? SESSION_MESSAGES.notFound : state.message}
        </p>
        <Link href="/dashboard" className="text-sm underline">
          대시보드로
        </Link>
      </main>
    );
  }

  const interview = state.interview;
  return (
    <main className="mx-auto flex w-full max-w-3xl flex-1 flex-col gap-6 px-4 py-12">
      <header className="flex flex-col gap-2">
        <Link href="/dashboard" className="text-sm text-zinc-500 underline">
          대시보드
        </Link>
        <h1 className="text-sm font-semibold text-zinc-600 dark:text-zinc-400">모의 면접</h1>
      </header>

      <section role="status" aria-live="polite" aria-label="면접 상태">
        {interview.step === "GENERATING_QUESTIONS" && <Notice tone="info">{SESSION_MESSAGES.generatingQuestions}</Notice>}
        {interview.step === "GENERATING_FOLLOW_UP" && <Notice tone="info">{SESSION_MESSAGES.generatingFollowUp}</Notice>}
        {interview.step !== "ANSWERING" && questionStream.streaming && (
          <p aria-label="받고 있는 질문" className="interviewer text-2xl sm:text-[1.7rem]">
            {questionStream.streaming.text}
          </p>
        )}
        {interview.step === "ENDED" && <Ended interview={interview} />}
      </section>

      {interview.step === "ANSWERING" && interview.currentQuestion && readAloud.supported && (
        <div className="flex flex-wrap items-center gap-3 text-sm">
          <label className="flex items-center gap-2">
            <input type="checkbox" checked={readAloud.on} onChange={(e) => readAloud.toggle(e.target.checked)} />
            질문 읽어 주기
          </label>
          <button type="button" onClick={readAloud.replay} className="underline">
            질문 다시 듣기
          </button>
        </div>
      )}

      {interview.step === "ANSWERING" && interview.currentQuestion && (
        <QuestionCard
          key={interview.currentQuestion.id}
          interviewId={id}
          question={interview.currentQuestion}
          questionCount={interview.questionCount}
          onAccepted={setInterview}
          display={questionStream.display(interview.currentQuestion.id, interview.currentQuestion.text)}
        />
      )}

      {interview.status === "IN_PROGRESS" && <AbandonButton id={id} onDone={setInterview} />}

      {interview.jobPosting && (
        <details className="rounded-lg bg-zinc-50 p-4 dark:bg-zinc-900">
          <summary className="cursor-pointer text-sm font-medium">
            면접 공고 보기{interview.jobPosting.deleted ? " (목록에서 삭제한 공고)" : ""}
          </summary>
          <p className="mt-3 whitespace-pre-wrap text-sm text-zinc-700 dark:text-zinc-300">{interview.jobPosting.rawText}</p>
        </details>
      )}
    </main>
  );
}

function Notice({ tone, children }: { tone: "info" | "error" | "done"; children: React.ReactNode }) {
  const colors = {
    info: "bg-amber-50 text-amber-900 dark:bg-amber-950 dark:text-amber-200",
    error: "bg-red-50 text-red-800 dark:bg-red-950 dark:text-red-200",
    done: "bg-emerald-50 text-emerald-900 dark:bg-emerald-950 dark:text-emerald-200",
  }[tone];
  return <div className={`flex flex-col gap-2 rounded-lg p-4 ${colors}`}>{children}</div>;
}

function Ended({ interview }: { interview: InterviewView }) {
  const refund = interview.refunded ? SESSION_MESSAGES.refunded : null;
  switch (interview.status) {
    case "COMPLETED":
    case "EVALUATED":
    case "EVAL_FAILED":
      return (
        <Notice tone="done">
          <p>{SESSION_MESSAGES.completed}</p>
          <p className="text-sm">제출한 답변 {interview.answerCount}개</p>
          <Link href={`/interviews/${interview.id}/report`} className="text-sm font-semibold underline">
            리포트 보기
          </Link>
        </Notice>
      );
    case "FAILED":
      return (
        <Notice tone="error">
          <p>{SESSION_MESSAGES.failed}</p>
          {refund && <p>{refund}</p>}
          <Link href="/interviews/new" className="text-sm font-semibold underline">
            다시 시작하기
          </Link>
        </Notice>
      );
    case "ABANDONED":
    case "EXPIRED":
      return (
        <Notice tone="error">
          <p>{interview.status === "ABANDONED" ? SESSION_MESSAGES.abandoned : SESSION_MESSAGES.expired}</p>
          <p>{refund ?? SESSION_MESSAGES.notRefunded}</p>
        </Notice>
      );
    default:
      return null;
  }
}

/** 남은 시간(밀리초). 서버가 준 값에서 시작해 화면에서만 줄인다. 시간 초과 판단은 서버가 한다 (REQ-ITV-04) */
function useCountdown(initialMillis: number) {
  const [remaining, setRemaining] = useState(initialMillis);
  useEffect(() => {
    const startedAt = performance.now();
    const timer = setInterval(() => {
      setRemaining(Math.max(0, initialMillis - (performance.now() - startedAt)));
    }, 250);
    return () => clearInterval(timer);
  }, [initialMillis]);
  return remaining;
}

/** 이보다 적게 남으면 막대와 숫자를 경고색으로 바꾼다 */
const LOW_TIME_MILLIS = 30_000;

function formatSeconds(millis: number) {
  const total = Math.ceil(millis / 1000);
  return `${Math.floor(total / 60)}:${String(total % 60).padStart(2, "0")}`;
}

function QuestionCard({
  interviewId,
  question,
  questionCount,
  onAccepted,
  display,
}: {
  interviewId: number;
  question: CurrentQuestion;
  questionCount: number;
  onAccepted: (interview: InterviewView) => void;
  /** 화면에 보일 질문 텍스트. 조각을 받는 중이면 앞부분이다 (REQ-RT-01) */
  display: { text: string; streaming: boolean };
}) {
  const [text, setText] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const answerRef = useRef<HTMLTextAreaElement>(null);
  // 말한 내용은 답변 칸에 덧붙이고, 사용자가 확인하고 고친 뒤 제출한다 (REQ-VOI-01)
  const voice = useVoiceAnswer((spoken) => setText((prev) => (prev.trim() ? `${prev.trimEnd()} ${spoken}` : spoken)));
  // 음성 답변을 쓸 수 없게 되면 텍스트 입력으로 바로 옮긴다 (REQ-VOI-02)
  useEffect(() => {
    if (voice.failure === "denied" || voice.failure === "failed") answerRef.current?.focus();
  }, [voice.failure]);
  // 이 질문의 제출 키. 실패 후 다시 보내도 같은 키를 써서 서버가 한 번만 처리하게 한다 (REQ-ITV-05)
  const key = useRef<string>(crypto.randomUUID());
  const remaining = useCountdown(question.remainingMillis);
  const ids = { title: useId(), answer: useId(), count: useId() };
  // 다른 화면으로 갔다가 돌아오면(Activity) 제출 중 상태가 남지 않게 한다
  useLayoutEffect(() => () => setPending(false), []);
  const timeOver = remaining <= 0;

  async function send(answer: string) {
    if (pending) return; // 더블 클릭
    if (countChars(answer) > ANSWER_MAX_LENGTH) {
      setError(SESSION_MESSAGES.tooLong);
      return;
    }
    setPending(true);
    setError(null);
    try {
      const accepted = await submitAnswer(interviewId, question.id, answer, key.current);
      onAccepted(accepted.interview);
    } catch (e) {
      setError(toUserMessage(e));
      setPending(false);
    }
  }

  function onSubmit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    void send(text);
  }

  const length = countChars(text);
  const limitMillis = question.timeLimitSeconds * 1000;
  const left = limitMillis > 0 ? Math.max(0, Math.min(1, remaining / limitMillis)) : 0;
  return (
    <section aria-labelledby={ids.title} className="flex flex-col gap-5">
      {/* 남은 시간 막대. 숫자는 아래 "남은 시간"이 읽어 주므로 화면 읽기에서는 숨긴다 */}
      <div className="time-bar" data-low={remaining <= LOW_TIME_MILLIS} aria-hidden="true">
        <span style={{ width: `${left * 100}%` }} />
      </div>
      <div className="flex flex-wrap items-center justify-between gap-2 text-sm text-zinc-500">
        <p>
          질문 {question.seq} / {questionCount}
          {question.followUpIndex > 0 && <span className="ml-2 rounded-full border border-zinc-300 px-2 py-0.5 dark:border-zinc-700">꼬리 질문 {question.followUpIndex}</span>}
          {question.followUpIndex === 0 && SOURCE_LABEL[question.source] && (
            <span className="ml-2 rounded-full bg-emerald-50 px-2 py-0.5 text-emerald-800 dark:bg-emerald-950 dark:text-emerald-200">{SOURCE_LABEL[question.source]}</span>
          )}
          <span className="ml-2">{question.competencyName}</span>
        </p>
        <p aria-label="남은 시간" className={timeOver ? "font-semibold text-red-600" : remaining <= LOW_TIME_MILLIS ? "font-semibold text-signal" : "tabular-nums"}>
          남은 시간 {formatSeconds(remaining)}
        </p>
      </div>
      <h2 id={ids.title} aria-busy={display.streaming} className="interviewer text-2xl text-ink sm:text-[1.7rem]">
        {display.text}
      </h2>
      {timeOver && (
        <p role="alert" className="text-sm text-red-600">
          {SESSION_MESSAGES.timeOver}
        </p>
      )}
      <form onSubmit={onSubmit} className="flex flex-col gap-2">
        <label htmlFor={ids.answer} className="font-medium">
          답변
        </label>
        <VoicePanel voice={voice} disabled={pending} />
        <textarea
          ref={answerRef}
          id={ids.answer}
          rows={8}
          value={text}
          onChange={(e) => setText(e.target.value)}
          aria-invalid={length > ANSWER_MAX_LENGTH ? true : undefined}
          aria-describedby={ids.count}
          className="rounded-lg border border-zinc-300 bg-white p-4 leading-relaxed dark:border-zinc-700 dark:bg-zinc-950"
        />
        <p id={ids.count} className={`text-right text-sm ${length > ANSWER_MAX_LENGTH ? "text-red-600" : "text-zinc-500"}`}>
          {length.toLocaleString("ko-KR")} / {ANSWER_MAX_LENGTH.toLocaleString("ko-KR")}자
        </p>
        {error && (
          <p role="alert" className="text-sm text-red-600">
            {error}
          </p>
        )}
        <div className="flex gap-3">
          <button
            type="submit"
            disabled={pending}
            className="rounded-lg bg-zinc-900 px-4 py-2 font-semibold text-white disabled:opacity-60 dark:bg-zinc-100 dark:text-zinc-900"
          >
            {pending ? "제출하는 중…" : "답변 제출"}
          </button>
          <button
            type="button"
            disabled={pending}
            onClick={() => void send("")}
            className="rounded-lg border border-zinc-300 px-4 py-2 disabled:opacity-60 dark:border-zinc-700"
          >
            건너뛰기
          </button>
        </div>
      </form>
    </section>
  );
}

/** 음성 답변 버튼과 안내 (REQ-VOI-01, 02) */
function VoicePanel({ voice, disabled }: { voice: ReturnType<typeof useVoiceAnswer>; disabled: boolean }) {
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-center gap-2">
        {voice.available && !voice.listening && (
          <button
            type="button"
            onClick={voice.start}
            disabled={disabled}
            className="rounded-lg border border-zinc-300 px-3 py-1.5 text-sm disabled:opacity-60 dark:border-zinc-700"
          >
            {voice.failure === "failed" ? "음성으로 다시 시도" : "음성으로 답하기"}
          </button>
        )}
        {voice.listening && (
          <button type="button" onClick={voice.stop} className="rounded-lg bg-red-700 px-3 py-1.5 text-sm font-semibold text-white">
            멈추기
          </button>
        )}
      </div>
      {voice.available && <p className="text-xs text-zinc-500">{VOICE_MESSAGES.privacy}</p>}
      {voice.listening && (
        <p role="status" className="text-sm text-zinc-600 dark:text-zinc-400">
          {VOICE_MESSAGES.listening}
        </p>
      )}
      {voice.listening && voice.interim && (
        <p aria-label="인식 중인 말" className="text-sm italic text-zinc-500">
          {voice.interim}
        </p>
      )}
      {voice.failure === "unsupported" && <p className="text-sm text-zinc-500">{VOICE_MESSAGES.unsupported}</p>}
      {(voice.failure === "denied" || voice.failure === "failed") && (
        <p role="alert" className="text-sm text-amber-800 dark:text-amber-300">
          {VOICE_MESSAGES[voice.failure]}
        </p>
      )}
    </div>
  );
}

function AbandonButton({ id, onDone }: { id: number; onDone: (interview: InterviewView) => void }) {
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);

  async function onClick() {
    if (!window.confirm("면접을 포기할까요? 답변이 없으면 이용권을 돌려드립니다.")) return;
    setPending(true);
    try {
      onDone(await abandonInterview(id));
    } catch (e) {
      setError(toUserMessage(e));
      setPending(false);
    }
  }

  return (
    <div className="flex flex-col gap-1">
      <button type="button" onClick={onClick} disabled={pending} className="self-start text-sm text-red-600 underline disabled:opacity-60">
        면접 포기
      </button>
      {error && (
        <p role="alert" className="text-sm text-red-600">
          {error}
        </p>
      )}
    </div>
  );
}
