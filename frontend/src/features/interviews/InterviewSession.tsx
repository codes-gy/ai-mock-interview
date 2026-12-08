"use client";

import { Page, PageHeader, SplitLayout } from "@/features/layout/Page";
import { FileText, Keyboard, Mic, Square, Volume2 } from "lucide-react";
import Link from "next/link";
import { useParams } from "next/navigation";
import { type FormEvent, useEffect, useId, useLayoutEffect, useRef, useState } from "react";
import { RequireAuth } from "@/features/auth/RequireAuth";
import { toUserMessage } from "@/lib/errors";
import { abandonInterview, ANSWER_MAX_LENGTH, countChars, type CurrentQuestion, type InterviewView, submitAnswer } from "./api";
import { useInterview } from "./useInterview";
import { useQuestionStream } from "./useQuestionStream";
import { spokenQuestion } from "./voice/spokenText";
import { useQuestionReading, useReadAloudSetting, useVoiceAnswer, VOICE_MESSAGES } from "./voice/voice";
import { badgeClass, buttonClass, cx } from "@/lib/ui";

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
  const readAloud = useReadAloudSetting();
  // 마이크 권한이 거부되면 다음 질문에서도 듣기를 시도하지 않는다 (REQ-VOI-02)
  const [micDenied, setMicDenied] = useState(false);

  if (state.kind === "loading") return <p className="p-8 text-muted">면접을 불러오고 있습니다…</p>;
  if (state.kind === "error") {
    return (
      <Page className="gap-4">
        <p role="alert" className="text-red-600">
          {state.notFound ? SESSION_MESSAGES.notFound : state.message}
        </p>
        <Link href="/dashboard" className="text-sm underline">
          대시보드로
        </Link>
      </Page>
    );
  }

  const interview = state.interview;
  return (
    <Page>
      <PageHeader
        title="모의 면접"
        back={{ href: "/dashboard", label: "대시보드" }}
        meta={<span>질문 {interview.questionCount}개</span>}
        actions={interview.status === "IN_PROGRESS" ? <AbandonButton id={id} onDone={setInterview} /> : undefined}
      />

      <SplitLayout
        asideLabel="면접 공고"
        aside={
          interview.jobPosting ? (
            <details open className="card group p-5">
              <summary className="flex cursor-pointer list-none items-center gap-2 text-sm font-semibold">
                <FileText aria-hidden="true" className="size-4 text-muted" />
                면접 공고 보기{interview.jobPosting.deleted ? " (목록에서 삭제한 공고)" : ""}
              </summary>
              <div
                tabIndex={0}
                role="region"
                aria-label="면접 공고 내용"
                className="mt-3 max-h-[60vh] overflow-y-auto rounded-xl bg-zinc-50 p-4 focus:outline-2 focus:outline-primary dark:bg-zinc-900"
              >
                <p className="whitespace-pre-wrap text-sm leading-relaxed text-zinc-700 dark:text-zinc-300">{interview.jobPosting.rawText}</p>
              </div>
            </details>
          ) : null
        }
      >

        <section role="status" aria-live="polite" aria-label="면접 상태" className="flex flex-col gap-3 empty:hidden">
          {interview.step === "GENERATING_QUESTIONS" && <Notice tone="info">{SESSION_MESSAGES.generatingQuestions}</Notice>}
          {interview.step === "GENERATING_FOLLOW_UP" && <Notice tone="info">{SESSION_MESSAGES.generatingFollowUp}</Notice>}
          {interview.step !== "ANSWERING" && questionStream.streaming && (
            <p aria-label="받고 있는 질문" className="card p-6 text-xl leading-snug font-bold">
              {questionStream.streaming.text}
            </p>
          )}
          {interview.step === "ENDED" && <Ended interview={interview} />}
        </section>

        {interview.step === "ANSWERING" && interview.currentQuestion && (
          <QuestionCard
            key={interview.currentQuestion.id}
            interviewId={id}
            question={interview.currentQuestion}
            questionCount={interview.questionCount}
            onAccepted={setInterview}
            display={questionStream.display(interview.currentQuestion.id, interview.currentQuestion.text)}
            readAloud={readAloud}
            micDenied={micDenied}
            onMicDenied={() => setMicDenied(true)}
          />
        )}

      </SplitLayout>
    </Page>
  );
}

function Notice({ tone, children }: { tone: "info" | "error" | "done"; children: React.ReactNode }) {
  const colors = {
    info: "bg-primary-soft text-primary-900 dark:bg-primary-950 dark:text-primary-200",
    error: "bg-red-50 text-red-800 dark:bg-red-950 dark:text-red-200",
    done: "bg-good-soft text-zinc-900 dark:bg-zinc-900 dark:text-zinc-100",
  }[tone];
  return <div className={`flex flex-col gap-2 rounded-2xl p-6 text-[1.05rem] font-medium ${colors}`}>{children}</div>;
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
          <Link href={`/interviews/${interview.id}/report`} className="text-sm font-semibold text-primary-700 hover:underline">
            리포트 보기
          </Link>
        </Notice>
      );
    case "FAILED":
      return (
        <Notice tone="error">
          <p>{SESSION_MESSAGES.failed}</p>
          {refund && <p>{refund}</p>}
          <Link href="/interviews/new" className="text-sm font-semibold text-primary-700 hover:underline">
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

/** 이보다 적게 남으면 타이머를 주황으로 바꾼다 */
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
  readAloud,
  micDenied,
  onMicDenied,
}: {
  interviewId: number;
  question: CurrentQuestion;
  questionCount: number;
  onAccepted: (interview: InterviewView) => void;
  /** 화면에 보일 질문 텍스트. 조각을 받는 중이면 앞부분이다 (REQ-RT-01) */
  display: { text: string; streaming: boolean };
  readAloud: ReturnType<typeof useReadAloudSetting>;
  micDenied: boolean;
  onMicDenied: () => void;
}) {
  const [text, setText] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [pending, setPending] = useState(false);
  const answerRef = useRef<HTMLTextAreaElement>(null);
  // 말한 내용은 답변 칸에 덧붙이고, 사용자가 확인하고 고친 뒤 제출한다 (REQ-VOI-01)
  const voice = useVoiceAnswer((spoken) => setText((prev) => (prev.trim() ? `${prev.trimEnd()} ${spoken}` : spoken)));
  // 기본은 말로 답한다. 음성을 쓸 수 없거나 사용자가 고르면 글로 답한다 (REQ-VOI-01, 02)
  const voicePossible = voice.available && !micDenied;
  const [choseText, setChoseText] = useState(false);
  const textMode = !voicePossible || choseText || voice.failure === "failed";
  const startListening = useRef(voice.start);
  useEffect(() => {
    startListening.current = voice.start;
  });
  const textModeRef = useRef(textMode);
  useEffect(() => {
    textModeRef.current = textMode;
  });
  // 질문을 글과 함께 읽고, 다 읽으면 바로 듣기 시작한다 (REQ-VOI-03, REQ-VOI-01)
  // 읽을 때는 "첫 번째 질문입니다."처럼 순서를 말하고 화면 글의 번호와 기호는 읽지 않는다 (spokenText.ts)
  const reading = useQuestionReading(spokenQuestion(question), readAloud.on, () => {
    if (!textModeRef.current) startListening.current();
  });
  useEffect(() => {
    if (voice.failure === "denied") onMicDenied();
  }, [voice.failure, onMicDenied]);
  // 글로 답하게 되면 입력 칸으로 바로 옮긴다 (REQ-VOI-02)
  useEffect(() => {
    if (textMode) answerRef.current?.focus();
  }, [textMode]);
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
  const low = remaining <= LOW_TIME_MILLIS;
  return (
    <section aria-labelledby={ids.title} className="flex flex-col gap-4">
      <div className="card flex flex-col gap-6 p-6 sm:p-8">
        <div className="flex items-start justify-between gap-4">
          <div className="flex flex-1 flex-col gap-2.5">
            <p className="text-sm font-semibold text-muted">
              질문 {question.seq} / {questionCount}
            </p>
            {/* 몇 번째 질문까지 왔는지. 숫자가 위에 있으므로 화면 읽기에서는 숨긴다 */}
            <span aria-hidden="true" className="h-1.5 max-w-xs rounded-full bg-zinc-100 dark:bg-zinc-800">
              <span className="block h-full rounded-full bg-primary" style={{ width: `${(question.seq / Math.max(1, questionCount)) * 100}%` }} />
            </span>
          </div>
          <TimerRing left={left} low={low || timeOver}>
            <span aria-label="남은 시간" className={`text-sm font-bold tabular-nums ${low || timeOver ? "text-caution" : ""}`}>
              <span className="sr-only">남은 시간 </span>
              {formatSeconds(remaining)}
            </span>
          </TimerRing>
        </div>
        <div className="flex flex-col gap-3">
          <p className="flex flex-wrap items-center gap-1.5 text-xs font-semibold">
            {question.followUpIndex > 0 && <span className={badgeClass("primary")}>꼬리 질문 {question.followUpIndex}</span>}
            {question.followUpIndex === 0 && SOURCE_LABEL[question.source] && (
              <span className={badgeClass("neutral")}>{SOURCE_LABEL[question.source]}</span>
            )}
            <span className="rounded-md bg-zinc-100 px-2 py-1 text-muted dark:bg-zinc-800">{question.competencyName}</span>
          </p>
          <h2 id={ids.title} aria-busy={display.streaming} className="text-[1.4rem] leading-snug font-bold sm:text-[1.6rem]">
            {display.text}
          </h2>
        </div>
        {timeOver && (
          <p role="alert" className="rounded-xl bg-caution-soft px-4 py-3 text-sm font-medium text-caution">
            {SESSION_MESSAGES.timeOver}
          </p>
        )}
      </div>

      <form onSubmit={onSubmit} className="card flex flex-col gap-4 p-6 sm:p-8">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <h3 className="text-lg font-bold">답변</h3>
          {readAloud.supported && (
            <div className="flex flex-wrap items-center gap-2 text-sm">
              <label className="flex cursor-pointer items-center gap-2 rounded-full bg-zinc-100 px-3 py-1.5 font-medium dark:bg-zinc-800">
                <input
                  type="checkbox"
                  checked={readAloud.on}
                  onChange={(e) => {
                    readAloud.toggle(e.target.checked);
                    if (!e.target.checked) reading.skip();
                  }}
                  className="accent-primary"
                />
                질문 읽어 주기
              </label>
              <button
                type="button"
                onClick={() => {
                  voice.stop();
                  reading.replay();
                }}
                className="flex items-center gap-1.5 rounded-full bg-zinc-100 px-3 py-1.5 font-medium hover:bg-zinc-200 dark:bg-zinc-800 dark:hover:bg-zinc-700"
              >
                <Volume2 aria-hidden="true" className="size-4 text-primary-700 dark:text-primary-300" />
                질문 다시 듣기
              </button>
            </div>
          )}
        </div>
        {!textMode && (
          <VoiceStage
            reading={reading.reading}
            listening={voice.listening}
            interim={voice.interim}
            hasText={text.trim() !== ""}
            disabled={pending}
            onStop={voice.stop}
            onRestart={voice.start}
            onChooseText={() => {
              voice.stop();
              reading.skip();
              setChoseText(true);
            }}
          />
        )}
        {textMode && (
          <VoiceFallback
            failure={micDenied ? "denied" : voice.failure}
            canUseVoice={voicePossible}
            disabled={pending}
            onUseVoice={() => {
              setChoseText(false);
              voice.start();
            }}
          />
        )}
        {voicePossible && <p className="text-xs text-muted">{VOICE_MESSAGES.privacy}</p>}
        {/* 글 입력 칸은 글로 답할 때, 또는 말로 답한 내용이 생겼을 때만 보인다(받아 적는 동안에도 쌓이는 것을 보여 준다) */}
        {(textMode || text.trim() !== "") && (
          <>
            <label htmlFor={ids.answer} className="sr-only">
              답변
            </label>
            <textarea
              ref={answerRef}
              id={ids.answer}
              rows={textMode ? 9 : 6}
              value={text}
              onChange={(e) => setText(e.target.value)}
              aria-invalid={length > ANSWER_MAX_LENGTH ? true : undefined}
              aria-describedby={ids.count}
              placeholder="상황, 맡은 일, 한 일, 결과 순서로 써 보세요."
              className="rounded-xl border border-zinc-200 bg-zinc-50 p-4 leading-relaxed focus:border-primary focus:bg-white focus:outline-none dark:border-zinc-700 dark:bg-zinc-900"
            />
            <p id={ids.count} className={`text-right text-sm tabular-nums ${length > ANSWER_MAX_LENGTH ? "text-red-600" : "text-muted"}`}>
              {length.toLocaleString("ko-KR")} / {ANSWER_MAX_LENGTH.toLocaleString("ko-KR")}자
            </p>
          </>
        )}
        {error && (
          <p role="alert" className="text-sm text-red-600">
            {error}
          </p>
        )}
        <div className="flex gap-3">
          {(textMode || (!voice.listening && text.trim() !== "")) && (
            <button type="submit" disabled={pending} className={buttonClass("primary", "md", "flex-1 sm:flex-none sm:px-10")}>
              {pending ? "제출하는 중…" : "답변 제출"}
            </button>
          )}
          <button type="button" disabled={pending} onClick={() => void send("")} className={buttonClass("secondary", "md")}>
            건너뛰기
          </button>
        </div>
      </form>
    </section>
  );
}

/** 남은 시간 원. 남은 비율만큼 파란 원이 남고, 얼마 남지 않으면 주황으로 바뀐다 */
function TimerRing({ left, low, children }: { left: number; low: boolean; children: React.ReactNode }) {
  const r = 26;
  const c = 2 * Math.PI * r;
  return (
    <div className="relative grid size-16 shrink-0 place-items-center">
      <svg aria-hidden="true" viewBox="0 0 64 64" className="timer-ring absolute inset-0 -rotate-90">
        <circle cx="32" cy="32" r={r} fill="none" strokeWidth="5" className="stroke-zinc-100 dark:stroke-zinc-800" />
        <circle
          cx="32"
          cy="32"
          r={r}
          fill="none"
          strokeWidth="5"
          strokeLinecap="round"
          strokeDasharray={c}
          strokeDashoffset={c * (1 - left)}
          className={low ? "stroke-caution" : "stroke-primary"}
        />
      </svg>
      {children}
    </div>
  );
}

/**
 * 말로 답하는 단계 (REQ-VOI-01). 질문 읽기, 듣기, 받아 적은 내용 확인 순서로 바뀐다.
 * 어느 단계에서든 글로 답하기로 바꿀 수 있다 (REQ-VOI-02).
 */
function VoiceStage({
  reading,
  listening,
  interim,
  hasText,
  disabled,
  onStop,
  onRestart,
  onChooseText,
}: {
  reading: boolean;
  listening: boolean;
  interim: string;
  hasText: boolean;
  disabled: boolean;
  onStop: () => void;
  onRestart: () => void;
  onChooseText: () => void;
}) {
  const message = reading ? VOICE_MESSAGES.waiting : listening ? VOICE_MESSAGES.listening : hasText ? VOICE_MESSAGES.ready : null;
  return (
    <div className="flex flex-col items-center gap-4 rounded-2xl bg-zinc-50 px-5 py-7 text-center dark:bg-zinc-800/60">
      <span
        aria-hidden="true"
        className={cx(
          "grid size-16 place-items-center rounded-full",
          listening ? "bg-red-600 text-white motion-safe:animate-pulse" : reading ? "bg-primary-soft text-primary-700 dark:bg-primary-950 dark:text-primary-300" : "bg-primary text-white",
        )}
      >
        {reading ? <Volume2 className="size-7" /> : <Mic className="size-7" />}
      </span>
      {message && (
        <p role="status" className="max-w-md text-sm font-medium text-zinc-700 dark:text-zinc-300">
          {message}
        </p>
      )}
      {listening && interim && (
        <p aria-label="인식 중인 말" className="max-w-md text-sm text-muted italic">
          {interim}
        </p>
      )}
      <div className="flex flex-wrap justify-center gap-2">
        {listening && (
          <button type="button" onClick={onStop} className={buttonClass("danger", "sm")}>
            <Square aria-hidden="true" className="size-3.5 fill-current" />
            말하기 끝
          </button>
        )}
        {!listening && !reading && (
          <button type="button" onClick={onRestart} disabled={disabled} className={buttonClass("primary", "sm")}>
            <Mic aria-hidden="true" className="size-4" />
            {hasText ? "다시 말하기" : "말하기 시작"}
          </button>
        )}
        <button type="button" onClick={onChooseText} disabled={disabled} className={buttonClass("secondary", "sm")}>
          <Keyboard aria-hidden="true" className="size-4" />
          글로 답하기
        </button>
      </div>
    </div>
  );
}

/** 글로 답하는 이유와 음성으로 돌아가는 버튼 (REQ-VOI-02) */
function VoiceFallback({
  failure,
  canUseVoice,
  disabled,
  onUseVoice,
}: {
  failure: "denied" | "unsupported" | "failed" | null;
  canUseVoice: boolean;
  disabled: boolean;
  onUseVoice: () => void;
}) {
  return (
    <div className="flex flex-col gap-2">
      {failure === "unsupported" && <p className="text-sm text-muted">{VOICE_MESSAGES.unsupported}</p>}
      {(failure === "denied" || failure === "failed") && (
        <p role="alert" className="rounded-xl bg-caution-soft px-4 py-3 text-sm text-caution dark:bg-zinc-800 dark:text-amber-300">
          {VOICE_MESSAGES[failure]}
        </p>
      )}
      {canUseVoice && (
        <button type="button" onClick={onUseVoice} disabled={disabled} className={buttonClass("secondary", "sm", "self-start")}>
          <Mic aria-hidden="true" className="size-4" />
          {failure === "failed" ? "음성으로 다시 시도" : "음성으로 답하기"}
        </button>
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
      <button type="button" onClick={onClick} disabled={pending} className={buttonClass("dangerOutline", "sm")}>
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
