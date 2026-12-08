import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { FakeEventSource } from "@/test/fake-event-source";
import { TEST_ME } from "@/test/msw/handlers";
import { server } from "@/test/msw/server";
import type { CurrentQuestion, InterviewView } from "./api";
import { InterviewSession } from "./InterviewSession";
import { type ListenHandlers, SpeechEngineContext, type SpeechEngine, type VoiceFailure } from "./voice/speech";
import { spokenQuestion } from "./voice/spokenText";
import { READ_ALOUD_KEY, VOICE_MESSAGES } from "./voice/voice";

vi.mock("next/navigation", () => ({ useRouter: () => ({ replace: vi.fn(), push: vi.fn() }), useParams: () => ({ id: "5" }) }));

/** 테스트가 브라우저 역할을 맡는 가짜 음성 엔진. 인식 결과와 오류를 테스트가 직접 일으킨다 */
class FakeSpeech implements SpeechEngine {
  recognitionSupported: boolean;
  synthesisSupported: boolean;
  spoken: string[] = [];
  cancels = 0;
  listens = 0;
  private handlers: ListenHandlers | null = null;
  private speechEnd: (() => void) | null = null;

  constructor({ recognition = true, synthesis = true } = {}) {
    this.recognitionSupported = recognition;
    this.synthesisSupported = synthesis;
  }

  listen(handlers: ListenHandlers) {
    this.listens++;
    this.handlers = handlers;
    return { stop: () => this.end() };
  }
  speak(text: string, onEnd?: () => void) {
    this.spoken.push(text);
    this.speechEnd = onEnd ?? null;
  }
  /** 끝 알림 대신 쓰는 타이머의 동작은 readingTimer.test.ts가 따로 확인한다 */
  speaking() {
    return false;
  }
  cancelSpeech() {
    this.cancels++;
    this.speechEnd = null;
  }
  /** 질문 읽기가 끝났다 (브라우저의 utterance end) */
  finishSpeaking() {
    const done = this.speechEnd;
    this.speechEnd = null;
    act(() => done?.());
  }
  get listening() {
    return this.handlers !== null;
  }

  interim(text: string) {
    act(() => this.handlers?.onInterim(text));
  }
  final(text: string) {
    act(() => this.handlers?.onFinal(text));
  }
  fail(kind: VoiceFailure) {
    act(() => {
      this.handlers?.onError(kind);
      this.end();
    });
  }
  private end() {
    const h = this.handlers;
    this.handlers = null;
    h?.onEnd();
  }
}

function question(overrides: Partial<CurrentQuestion> = {}): CurrentQuestion {
  return {
    id: 11, seq: 1, followUpIndex: 0, competencyName: "문제 해결", text: "어려운 문제를 해결한 경험을 말해 주세요.", source: "JD",
    askedAt: "2026-12-05T00:00:00Z", deadline: "2026-12-05T00:03:00Z", timeLimitSeconds: 180, remainingMillis: 180_000,
    ...overrides,
  };
}

function interview(overrides: Partial<InterviewView> = {}): InterviewView {
  return {
    id: 5, status: "IN_PROGRESS", step: "ANSWERING", questionGenerationStatus: "DONE", questionCount: 3, answerCount: 0,
    currentQuestion: question(), jobPosting: null, refunded: false, startedAt: "2026-12-05T00:00:00Z",
    lastActivityAt: "2026-12-05T00:00:00Z", expiresAt: "2026-12-06T00:00:00Z", endedAt: null, serverTime: "2026-12-05T00:00:00Z",
    ...overrides,
  };
}

const NEXT = question({ id: 13, seq: 2, text: "협업하며 갈등을 푼 경험을 말해 주세요." });

/** 답변을 받으면 다음 질문으로 넘어간다. 받은 본문을 기록한다 */
function serve() {
  const bodies: unknown[] = [];
  server.use(
    http.get("*/api/interviews/5", () => HttpResponse.json(interview())),
    http.post("*/api/interviews/5/answers", async ({ request }) => {
      bodies.push(await request.json());
      return HttpResponse.json(
        { answerId: 1, questionId: 11, skipped: false, timedOut: false, submittedAt: "2026-12-05T00:01:00Z", interview: interview({ currentQuestion: NEXT }) },
        { status: 202 },
      );
    }),
  );
  return bodies;
}

function renderWith(engine: SpeechEngine) {
  return render(
    <SpeechEngineContext value={engine}>
      <InterviewSession id={5} />
    </SpeechEngineContext>,
  );
}

beforeEach(() => {
  FakeEventSource.install();
  server.use(http.get("*/api/me", () => HttpResponse.json(TEST_ME)));
  try {
    window.localStorage.clear();
  } catch {
    // 저장소가 없는 환경
  }
});

afterEach(() => {
  vi.restoreAllMocks();
  vi.unstubAllGlobals();
});

describe("음성 답변", () => {
  it("[REQ-VOI-01] 질문을 다 읽으면 자동으로 듣기 시작하고, 받아 적은 답변을 확인하고 고친 뒤 제출한다", async () => {
    const bodies = serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();

    // 질문은 글과 함께 바로 읽는다. 읽는 동안에는 듣지 않는다(질문 소리를 답으로 알아듣지 않게)
    await waitFor(() => expect(speech.spoken).toEqual([spokenQuestion(question())]));
    expect(screen.getByText(VOICE_MESSAGES.waiting)).toBeInTheDocument();
    expect(speech.listening).toBe(false);
    // 음성이 브라우저 회사 서버로 갈 수 있음을 알린다
    expect(screen.getByText(VOICE_MESSAGES.privacy)).toBeInTheDocument();
    // 말로 답하는 동안에는 글 입력 칸을 보이지 않는다
    expect(screen.queryByLabelText("답변")).not.toBeInTheDocument();

    speech.finishSpeaking();
    expect(speech.listening).toBe(true);
    expect(screen.getByText(VOICE_MESSAGES.listening)).toBeInTheDocument();
    speech.interim("캐시를 도입");
    expect(screen.getByLabelText("인식 중인 말")).toHaveTextContent("캐시를 도입");
    speech.final("캐시를 도입했습니다");
    speech.final("응답 시간이 줄었습니다");
    await user.click(screen.getByRole("button", { name: "말하기 끝" }));

    const answer = screen.getByLabelText("답변");
    expect(answer).toHaveValue("캐시를 도입했습니다 응답 시간이 줄었습니다");
    expect(screen.queryByLabelText("인식 중인 말")).not.toBeInTheDocument();
    await user.type(answer, " 40%");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));

    await screen.findByText(/질문 2 \/ 3/);
    expect(bodies).toEqual([{ questionId: 11, text: "캐시를 도입했습니다 응답 시간이 줄었습니다 40%" }]);
    // 다음 질문도 읽고, 다 읽으면 다시 듣는다
    await waitFor(() => expect(speech.spoken).toEqual([spokenQuestion(question()), spokenQuestion(NEXT)]));
    speech.finishSpeaking();
    expect(speech.listening).toBe(true);
    expect(speech.listens).toBe(2);
  });

  it("[REQ-VOI-01] 말하기를 끝낸 뒤 다시 말하면 앞 내용 뒤에 덧붙인다", async () => {
    serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();
    await waitFor(() => expect(speech.spoken).toHaveLength(1));
    speech.finishSpeaking();
    speech.final("먼저 말한 문장.");
    await user.click(screen.getByRole("button", { name: "말하기 끝" }));

    await user.click(screen.getByRole("button", { name: "다시 말하기" }));
    speech.final("이어서 말한 문장");

    expect(screen.getByLabelText("답변")).toHaveValue("먼저 말한 문장. 이어서 말한 문장");
    expect(speech.listens).toBe(2);
  });

  it("[REQ-VOI-02] 글로 답하기를 고르면 듣기를 멈추고 글 입력 칸으로 바꾸며, 음성으로 돌아갈 수 있다", async () => {
    const bodies = serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();
    await waitFor(() => expect(speech.spoken).toHaveLength(1));
    speech.finishSpeaking();
    expect(speech.listening).toBe(true);

    await user.click(screen.getByRole("button", { name: "글로 답하기" }));
    expect(speech.listening).toBe(false);
    const answer = screen.getByLabelText("답변");
    await waitFor(() => expect(answer).toHaveFocus());
    await user.type(answer, "조용한 곳이라 글로 답합니다");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    await screen.findByText(/질문 2 \/ 3/);
    expect(bodies).toEqual([{ questionId: 11, text: "조용한 곳이라 글로 답합니다" }]);

    // 글로 답하기는 그 질문에만 적용된다. 다음 질문은 다시 음성으로 받는다
    await waitFor(() => expect(speech.spoken).toHaveLength(2));
    speech.finishSpeaking();
    expect(speech.listening).toBe(true);
    await user.click(screen.getByRole("button", { name: "글로 답하기" }));
    await user.click(screen.getByRole("button", { name: "음성으로 답하기" }));
    expect(speech.listening).toBe(true);
  });

  it("[REQ-VOI-02] 마이크 권한이 거부되면 글 입력으로 바꾸고 이유를 알려 준다", async () => {
    const bodies = serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();
    await waitFor(() => expect(speech.spoken).toHaveLength(1));
    speech.finishSpeaking();
    speech.fail("denied");

    expect(screen.getByRole("alert")).toHaveTextContent(VOICE_MESSAGES.denied);
    expect(screen.queryByRole("button", { name: "음성으로 답하기" })).not.toBeInTheDocument();
    const answer = screen.getByLabelText("답변");
    await waitFor(() => expect(answer).toHaveFocus());
    await user.type(answer, "텍스트로 답합니다");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    await screen.findByText(/질문 2 \/ 3/);
    expect(bodies).toEqual([{ questionId: 11, text: "텍스트로 답합니다" }]);
    // 권한이 없으면 다음 질문에서도 듣기를 시도하지 않는다
    await waitFor(() => expect(speech.spoken).toHaveLength(2));
    speech.finishSpeaking();
    expect(speech.listens).toBe(1);
  });

  it("[REQ-VOI-02] 음성 인식을 지원하지 않는 브라우저는 처음부터 글 입력이고 이유를 알려 준다", async () => {
    serve();
    const speech = new FakeSpeech({ recognition: false });
    renderWith(speech);

    expect(await screen.findByText(VOICE_MESSAGES.unsupported)).toBeInTheDocument();
    expect(screen.queryByText(VOICE_MESSAGES.privacy)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "음성으로 답하기" })).not.toBeInTheDocument();
    expect(screen.getByLabelText("답변")).toBeEnabled();
    // 질문은 여전히 소리로도 읽는다
    await waitFor(() => expect(speech.spoken).toEqual([spokenQuestion(question())]));
  });

  it("[REQ-VOI-02] 인식에 실패하면 알아들은 부분은 남기고 글 입력으로 바꾸며, 다시 시도할 수 있다", async () => {
    serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();
    await waitFor(() => expect(speech.spoken).toHaveLength(1));
    speech.finishSpeaking();
    speech.final("앞부분");
    speech.fail("failed");

    expect(screen.getByRole("alert")).toHaveTextContent(VOICE_MESSAGES.failed);
    expect(screen.getByLabelText("답변")).toHaveValue("앞부분");
    await waitFor(() => expect(screen.getByLabelText("답변")).toHaveFocus());
    await user.click(screen.getByRole("button", { name: "음성으로 다시 시도" }));
    expect(speech.listens).toBe(2);
    expect(screen.queryByRole("alert")).not.toBeInTheDocument();
  });

  it("[REQ-VOI-02] 실제 브라우저 구현은 마이크 권한 거부(not-allowed)를 권한 거부로, 그 밖의 오류를 인식 실패로 구분한다", async () => {
    const { failureOf } = await import("./voice/speech");
    expect(failureOf("not-allowed")).toBe("denied");
    expect(failureOf("service-not-allowed")).toBe("denied");
    expect(["no-speech", "audio-capture", "network", "aborted"].map(failureOf)).toEqual(["failed", "failed", "failed", "failed"]);
  });

  it("[REQ-VOI-02] 실제 브라우저 구현은 음성 인식이 없으면 미지원, 마이크를 거부하면 권한 거부로 알린다", async () => {
    const { browserSpeechEngine } = await import("./voice/speech");
    const failures: VoiceFailure[] = [];
    const handlers = { onInterim: () => undefined, onFinal: () => undefined, onError: (f: VoiceFailure) => failures.push(f), onEnd: () => undefined };

    const unsupported = browserSpeechEngine();
    expect(unsupported.recognitionSupported).toBe(false);
    unsupported.listen(handlers);
    await waitFor(() => expect(failures).toEqual(["unsupported"]));

    vi.stubGlobal("webkitSpeechRecognition", class {});
    vi.stubGlobal("navigator", { mediaDevices: { getUserMedia: () => Promise.reject(Object.assign(new Error("거부"), { name: "NotAllowedError" })) } });
    browserSpeechEngine().listen(handlers);
    await waitFor(() => expect(failures).toEqual(["unsupported", "denied"]));
  });

  it("[REQ-VOI-03] 실제 브라우저 구현은 음성 합성이 없으면 읽기를 바로 끝난 것으로 알린다 (듣기가 멈춰 있지 않게)", async () => {
    const { browserSpeechEngine } = await import("./voice/speech");
    const ended = vi.fn();
    browserSpeechEngine().speak("질문", ended);
    await waitFor(() => expect(ended).toHaveBeenCalledTimes(1));
  });
});

describe("브라우저 음성 합성", () => {
  /** speechSynthesis를 흉내 낸다. 읽은 문장과 쓴 음성, 속도를 기록하고 끝 알림은 테스트가 보낸다 */
  function stubSynthesis(voices: Array<{ name: string; lang: string }>) {
    const spoken: Array<{ text: string; voice: string | undefined; rate: number; lang: string }> = [];
    const queue: Array<{ onend: (() => void) | null }> = [];
    vi.stubGlobal(
      "SpeechSynthesisUtterance",
      class {
        text: string;
        lang = "";
        rate = 1;
        pitch = 1;
        voice: { name: string } | null = null;
        onend: (() => void) | null = null;
        onerror: (() => void) | null = null;
        constructor(text: string) {
          this.text = text;
        }
      },
    );
    const synthesis = {
      getVoices: () => voices.map((v) => ({ ...v, localService: true, voiceURI: v.name, default: false })),
      cancel: vi.fn(),
      speak: (u: { text: string; voice: { name: string } | null; rate: number; lang: string; onend: (() => void) | null }) => {
        spoken.push({ text: u.text, voice: u.voice?.name, rate: u.rate, lang: u.lang });
        queue.push(u);
      },
      addEventListener: vi.fn(),
    };
    vi.stubGlobal("speechSynthesis", synthesis);
    Object.defineProperty(window, "speechSynthesis", { value: synthesis, configurable: true });
    const finishNext = () => queue.shift()?.onend?.();
    return { spoken, finishNext, synthesis };
  }

  afterEach(() => {
    Reflect.deleteProperty(window, "speechSynthesis");
  });

  it("[REQ-VOI-03] 문장마다 나눠 차례로 읽고, 자연스러운 한국어 음성과 조금 느린 속도를 쓰며, 마지막 문장이 끝나야 끝을 알린다", async () => {
    const { browserSpeechEngine } = await import("./voice/speech");
    const { spoken, finishNext, synthesis } = stubSynthesis([
      { name: "Microsoft Heami - Korean (Korea)", lang: "ko-KR" },
      { name: "Microsoft SunHi Online (Natural) - Korean (Korea)", lang: "ko-KR" },
    ]);
    const ended = vi.fn();

    browserSpeechEngine().speak("첫 번째 질문입니다. 어떤 일을 했나요?", ended);

    expect(synthesis.cancel).toHaveBeenCalled(); // 앞의 읽기는 멈춘다
    expect(spoken.map((s) => s.text)).toEqual(["첫 번째 질문입니다.", "어떤 일을 했나요?"]);
    expect(new Set(spoken.map((s) => s.voice))).toEqual(new Set(["Microsoft SunHi Online (Natural) - Korean (Korea)"]));
    expect(spoken.every((s) => s.lang === "ko-KR" && s.rate > 0.85 && s.rate < 1)).toBe(true);
    finishNext();
    expect(ended).not.toHaveBeenCalled();
    finishNext();
    expect(ended).toHaveBeenCalledTimes(1);
  });

  it("[REQ-VOI-03] 경계 한국어 음성이 없으면 음성을 지정하지 않고 언어만 한국어로 둔다", async () => {
    const { browserSpeechEngine } = await import("./voice/speech");
    const { spoken } = stubSynthesis([{ name: "Samantha", lang: "en-US" }]);

    browserSpeechEngine().speak("질문입니다.");

    expect(spoken).toEqual([{ text: "질문입니다.", voice: undefined, rate: spoken[0].rate, lang: "ko-KR" }]);
  });
});

describe("질문 읽어 주기", () => {
  it("[REQ-VOI-03] 기본으로 켜져 있어 질문이 나오면 글과 함께 읽고, 다음 질문도 읽으며, 다시 들을 수 있다", async () => {
    serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();

    expect(await screen.findByRole("checkbox", { name: "질문 읽어 주기" })).toBeChecked();
    await waitFor(() => expect(speech.spoken).toEqual([spokenQuestion(question())]));

    await user.click(screen.getByRole("button", { name: "글로 답하기" }));
    await user.type(screen.getByLabelText("답변"), "답변");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    await screen.findByText(/질문 2 \/ 3/);
    await waitFor(() => expect(speech.spoken).toEqual([spokenQuestion(question()), spokenQuestion(NEXT)]));
    await user.click(screen.getByRole("button", { name: "질문 다시 듣기" }));
    expect(speech.spoken.at(-1)).toBe(spokenQuestion(NEXT));
  });

  it("[REQ-VOI-03] 끄면 읽던 것을 멈추고 바로 듣기 시작하며, 다음 질문부터 읽지 않고, 끈 설정을 기억한다", async () => {
    serve();
    const speech = new FakeSpeech();
    const { unmount } = renderWith(speech);
    const user = userEvent.setup();
    const toggle = await screen.findByRole("checkbox", { name: "질문 읽어 주기" });
    await waitFor(() => expect(speech.spoken).toEqual([spokenQuestion(question())]));

    const cancelsBefore = speech.cancels;
    await user.click(toggle);
    expect(speech.cancels).toBeGreaterThan(cancelsBefore);
    expect(speech.listening).toBe(true);
    speech.final("답변");
    await user.click(screen.getByRole("button", { name: "말하기 끝" }));
    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    await screen.findByText(/질문 2 \/ 3/);

    expect(speech.spoken).toEqual([spokenQuestion(question())]);
    // 읽지 않으면 다음 질문은 바로 듣는다
    await waitFor(() => expect(speech.listens).toBe(2));
    expect(window.localStorage.getItem(READ_ALOUD_KEY)).toBe("off");

    unmount();
    const again = new FakeSpeech();
    renderWith(again);
    expect(await screen.findByRole("checkbox", { name: "질문 읽어 주기" })).not.toBeChecked();
    await waitFor(() => expect(again.listening).toBe(true));
    expect(again.spoken).toEqual([]);
  });

  it("[REQ-VOI-03] 브라우저 저장소를 쓸 수 없어도 기본으로 읽고, 켜고 끌 수 있다", async () => {
    serve();
    vi.spyOn(Storage.prototype, "getItem").mockImplementation(() => {
      throw new Error("저장소 차단");
    });
    vi.spyOn(Storage.prototype, "setItem").mockImplementation(() => {
      throw new Error("저장소 차단");
    });
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();

    await waitFor(() => expect(speech.spoken).toEqual([spokenQuestion(question())]));
    await user.click(await screen.findByRole("checkbox", { name: "질문 읽어 주기" }));
    expect(screen.getByRole("checkbox", { name: "질문 읽어 주기" })).not.toBeChecked();
  });

  it("[REQ-VOI-03] 음성 합성을 지원하지 않으면 읽어 주기 설정을 보이지 않고 바로 듣는다", async () => {
    serve();
    const speech = new FakeSpeech({ synthesis: false });
    renderWith(speech);
    await waitFor(() => expect(speech.listening).toBe(true));

    expect(screen.queryByRole("checkbox", { name: "질문 읽어 주기" })).not.toBeInTheDocument();
  });
});
