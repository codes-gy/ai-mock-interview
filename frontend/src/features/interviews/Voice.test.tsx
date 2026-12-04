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

  constructor({ recognition = true, synthesis = true } = {}) {
    this.recognitionSupported = recognition;
    this.synthesisSupported = synthesis;
  }

  listen(handlers: ListenHandlers) {
    this.listens++;
    this.handlers = handlers;
    return { stop: () => this.end() };
  }
  speak(text: string) {
    this.spoken.push(text);
  }
  cancelSpeech() {
    this.cancels++;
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
  it("[REQ-VOI-01] 말한 내용을 답변 칸에 텍스트로 옮기고, 사용자가 고친 뒤 제출한 텍스트를 보낸다", async () => {
    const bodies = serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();

    // 음성이 브라우저 회사 서버로 갈 수 있음을 시작 전에 알린다
    expect(await screen.findByText(VOICE_MESSAGES.privacy)).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "음성으로 답하기" }));
    expect(screen.getByText(VOICE_MESSAGES.listening)).toBeInTheDocument();
    speech.interim("캐시를 도입");
    expect(screen.getByLabelText("인식 중인 말")).toHaveTextContent("캐시를 도입");
    speech.final("캐시를 도입했습니다");
    speech.final("응답 시간이 줄었습니다");
    await user.click(screen.getByRole("button", { name: "멈추기" }));

    const answer = screen.getByLabelText("답변");
    expect(answer).toHaveValue("캐시를 도입했습니다 응답 시간이 줄었습니다");
    expect(screen.queryByLabelText("인식 중인 말")).not.toBeInTheDocument();
    await user.type(answer, " 40%");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));

    await screen.findByText(/질문 2 \/ 3/);
    expect(bodies).toEqual([{ questionId: 11, text: "캐시를 도입했습니다 응답 시간이 줄었습니다 40%" }]);
  });

  it("[REQ-VOI-01] 이미 쓴 답변 뒤에 인식한 말을 덧붙이고, 답하는 동안 질문 읽기를 멈춘다", async () => {
    serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();
    await user.type(await screen.findByLabelText("답변"), "먼저 쓴 문장.");

    await user.click(screen.getByRole("button", { name: "음성으로 답하기" }));
    speech.final("이어서 말한 문장");

    expect(screen.getByLabelText("답변")).toHaveValue("먼저 쓴 문장. 이어서 말한 문장");
    expect(speech.cancels).toBeGreaterThan(0);
  });

  it("[REQ-VOI-02] 마이크 권한이 거부되면 텍스트 입력으로 바꾸고 이유를 알려 준다", async () => {
    const bodies = serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "음성으로 답하기" }));
    speech.fail("denied");

    expect(screen.getByRole("alert")).toHaveTextContent(VOICE_MESSAGES.denied);
    expect(screen.queryByRole("button", { name: "음성으로 답하기" })).not.toBeInTheDocument();
    const answer = screen.getByLabelText("답변");
    await waitFor(() => expect(answer).toHaveFocus());
    await user.type(answer, "텍스트로 답합니다");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    await screen.findByText(/질문 2 \/ 3/);
    expect(bodies).toEqual([{ questionId: 11, text: "텍스트로 답합니다" }]);
  });

  it("[REQ-VOI-02] 음성 인식을 지원하지 않는 브라우저는 처음부터 텍스트 입력이고 이유를 알려 준다", async () => {
    serve();
    renderWith(new FakeSpeech({ recognition: false }));

    expect(await screen.findByText(VOICE_MESSAGES.unsupported)).toBeInTheDocument();
    expect(screen.queryByText(VOICE_MESSAGES.privacy)).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "음성으로 답하기" })).not.toBeInTheDocument();
    expect(screen.getByLabelText("답변")).toBeEnabled();
  });

  it("[REQ-VOI-02] 인식에 실패하면 알아들은 부분은 남기고 텍스트 입력으로 바꾸며, 다시 시도할 수 있다", async () => {
    serve();
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();

    await user.click(await screen.findByRole("button", { name: "음성으로 답하기" }));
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
});

describe("질문 읽어 주기", () => {
  it("[REQ-VOI-03] 켜면 지금 질문을 읽고, 다음 질문이 나오면 그 질문을 읽는다. 설정은 다음에 들어와도 남는다", async () => {
    serve();
    const speech = new FakeSpeech();
    const { unmount } = renderWith(speech);
    const user = userEvent.setup();

    const toggle = await screen.findByRole("checkbox", { name: "질문 읽어 주기" });
    expect(toggle).not.toBeChecked();
    expect(speech.spoken).toEqual([]);
    await user.click(toggle);
    expect(speech.spoken).toEqual([question().text]);

    await user.type(screen.getByLabelText("답변"), "답변");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    await screen.findByText(/질문 2 \/ 3/);
    await waitFor(() => expect(speech.spoken).toEqual([question().text, NEXT.text]));
    await user.click(screen.getByRole("button", { name: "질문 다시 듣기" }));
    expect(speech.spoken.at(-1)).toBe(NEXT.text);

    unmount();
    expect(window.localStorage.getItem(READ_ALOUD_KEY)).toBe("on");
    const again = new FakeSpeech();
    renderWith(again);
    expect(await screen.findByRole("checkbox", { name: "질문 읽어 주기" })).toBeChecked();
    // 읽기는 화면이 그려진 뒤의 효과에서 일어난다
    await waitFor(() => expect(again.spoken).toEqual([question().text]));
  });

  it("[REQ-VOI-03] 끄면 읽던 것을 멈추고 다음 질문부터 읽지 않는다", async () => {
    serve();
    window.localStorage.setItem(READ_ALOUD_KEY, "on");
    const speech = new FakeSpeech();
    renderWith(speech);
    const user = userEvent.setup();
    const toggle = await screen.findByRole("checkbox", { name: "질문 읽어 주기" });
    await waitFor(() => expect(speech.spoken).toEqual([question().text]));

    const cancelsBefore = speech.cancels;
    await user.click(toggle);
    expect(speech.cancels).toBe(cancelsBefore + 1);
    await user.type(screen.getByLabelText("답변"), "답변");
    await user.click(screen.getByRole("button", { name: "답변 제출" }));
    await screen.findByText(/질문 2 \/ 3/);

    expect(speech.spoken).toEqual([question().text]);
    expect(window.localStorage.getItem(READ_ALOUD_KEY)).toBe("off");
  });

  it("[REQ-VOI-03] 브라우저 저장소를 쓸 수 없어도 읽어 주기를 켜고 끌 수 있다", async () => {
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

    await user.click(await screen.findByRole("checkbox", { name: "질문 읽어 주기" }));

    expect(speech.spoken).toEqual([question().text]);
  });

  it("[REQ-VOI-03] 음성 합성을 지원하지 않으면 읽어 주기 설정을 보이지 않는다", async () => {
    serve();
    renderWith(new FakeSpeech({ synthesis: false }));
    await screen.findByLabelText("답변");

    expect(screen.queryByRole("checkbox", { name: "질문 읽어 주기" })).not.toBeInTheDocument();
  });
});
