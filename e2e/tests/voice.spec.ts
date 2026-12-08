import { expect, type Page, test } from "@playwright/test";
import { postingPageUrl } from "./posting-page";

/**
 * S6 음성 면접 (REQ-VOI-01, 02, 03). 면접은 질문을 읽은 뒤 자동으로 음성 답변을 듣기 시작한다.
 * 음성을 쓸 수 없으면 텍스트 입력으로 바뀌고 안내를 받는다.
 * Playwright의 가짜 미디어 장치(--use-fake-device-for-media-stream)로 마이크를 흉내 낸다.
 * 브라우저의 실제 음성 인식 결과(말을 텍스트로 바꾼 내용)는 자동화할 수 없어 프론트 테스트(가짜 엔진)로 검증한다 (docs/03-testing.md 10장).
 * 개인정보는 형식만 맞춘 가짜 값이다.
 */
const PASSWORD = "e2e-password-1234";
const POSTING =
  "백엔드 개발자를 찾습니다. Kotlin과 Spring Boot로 대규모 트래픽을 처리한 경험이 있는 분, " +
  "장애 대응과 성능 개선 경험, 다른 직군과 협업하며 문제를 해결한 경험을 중요하게 봅니다.";
const ANSWER = "주문 서비스의 응답 지연을 줄이려고 캐시를 도입했고, 평균 응답 시간을 40% 줄였습니다.";

const UNSUPPORTED = "이 브라우저는 음성 인식을 지원하지 않아 텍스트로 답변합니다.";
const FAILED = "음성을 알아듣지 못했습니다.";
const DENIED = "마이크 권한이 없어 음성으로 답할 수 없습니다.";

test.use({ launchOptions: { args: ["--use-fake-device-for-media-stream"] } });

async function startInterview(page: Page, prefix: string) {
  await page.goto("/signup");
  await page.getByLabel("이메일").fill(`e2e+${prefix}-${crypto.randomUUID()}@example.test`);
  await page.getByLabel("비밀번호").fill(PASSWORD);
  await page.getByRole("button", { name: "가입하기", exact: true }).click();
  await expect(page).toHaveURL(/\/dashboard$/);
  await page.goto("/job-postings/new");
  await page.getByLabel("공고 주소").fill(await postingPageUrl(POSTING));
  await page.getByRole("button", { name: "공고 읽고 역량 분석" }).click();
  await expect(page.getByRole("list", { name: "요구 역량" })).toBeVisible();
  await page.goto("/interviews/new");
  await page.getByLabel("질문 수").fill("3");
  await page.getByRole("button", { name: "면접 시작" }).click();
  await expect(page.getByText(/질문 1 \/ 3/)).toBeVisible();
}

/** 텍스트로 답해 다음 단계(꼬리 질문)로 넘어간다 */
async function answerByText(page: Page) {
  const answer = page.getByLabel("답변", { exact: true });
  await answer.fill(ANSWER);
  await page.getByRole("button", { name: "답변 제출" }).click();
  await expect(page.getByText("꼬리 질문 1")).toBeVisible();
}

test.describe("음성 면접", () => {
  test("[S6][REQ-VOI-02] 음성 인식을 지원하지 않는 브라우저는 텍스트 입력으로 답하고 이유를 안내받는다", async ({ page }) => {
    await page.addInitScript(() => {
      const w = window as unknown as Record<string, unknown>;
      delete w.SpeechRecognition;
      delete w.webkitSpeechRecognition;
    });
    await startInterview(page, "voice-unsupported");

    await expect(page.getByText(UNSUPPORTED)).toBeVisible();
    await expect(page.getByRole("button", { name: "음성으로 답하기" })).toHaveCount(0);
    await answerByText(page);
  });

  test("[S6][REQ-VOI-02] 마이크 권한을 거부하면 텍스트 입력으로 바뀌고 이유를 안내받는다", async ({ page }) => {
    // 헤드리스 Chromium은 가짜 마이크 권한 요청을 거부하게 만들 수 없어(--deny-permission-prompts도 적용되지 않음),
    // 사용자가 권한 요청을 거부했을 때 브라우저가 돌려주는 결과(NotAllowedError)를 그대로 흉내 낸다
    await page.addInitScript(() => {
      navigator.mediaDevices.getUserMedia = () => Promise.reject(new DOMException("Permission denied", "NotAllowedError"));
    });
    test.setTimeout(90_000);
    await startInterview(page, "voice-denied");

    // 아무 버튼도 누르지 않는다. 질문을 다 읽으면 자동으로 마이크를 요청하고, 거부되면 글 입력으로 바뀐다.
    // 읽기가 끝나는 시점은 브라우저마다 달라서(리눅스 헤드리스는 바로, 윈도우는 정해 둔 시간 뒤) 중간 상태는 확인하지 않는다
    await expect(page.getByText(DENIED, { exact: false })).toBeVisible({ timeout: 60_000 });
    await expect(page.getByRole("button", { name: "음성으로 답하기" })).toHaveCount(0);
    await expect(page.getByLabel("답변", { exact: true })).toBeFocused();
    await answerByText(page);
  });

  test("[S6][REQ-VOI-01][REQ-VOI-02] 마이크를 허용해도 음성 인식이 실패하면 텍스트 입력으로 바뀌고 안내와 다시 시도를 보여 준다", async ({ page, context }) => {
    test.setTimeout(90_000);
    await context.grantPermissions(["microphone"]);
    await startInterview(page, "voice-granted");

    // 질문 읽어 주기는 기본으로 켜져 있고, 다 읽으면 버튼을 누르지 않아도 자동으로 듣기 시작한다.
    // 읽기와 듣기가 끝나는 시점은 브라우저마다 달라서 중간 상태(듣는 중)는 확인하지 않는다
    await expect(page.getByRole("checkbox", { name: "질문 읽어 주기" })).toBeChecked();

    // 가짜 마이크 소리(삐 소리)는 말이 아니고, Playwright의 Chromium에는 음성 인식 서비스가 없어 인식은 결과 없이 실패한다.
    // 실패하면 텍스트 입력으로 바뀌고 안내와 다시 시도 버튼이 나온다
    await expect(page.getByText(FAILED, { exact: false })).toBeVisible({ timeout: 60_000 });
    await expect(page.getByText("듣고 있습니다.", { exact: false })).toHaveCount(0);
    await expect(page.getByRole("button", { name: "음성으로 다시 시도" })).toBeVisible();
    await expect(page.getByLabel("답변", { exact: true })).toBeFocused();
    await answerByText(page);
  });
});
