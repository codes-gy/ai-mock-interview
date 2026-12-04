package com.mockinterview.interview.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.ZoneId

/** 면접 진행 규칙 (기획서 6.3절, 7장 정책 값). 경계값은 정책 값 바로 안쪽과 바로 바깥쪽을 함께 본다. */
class InterviewRulesTest {

    private val rules = InterviewRules(
        maxFollowUps = 2,
        answerTimeLimit = Duration.ofSeconds(180),
        maxAnswerLength = 3_000,
        expireAfter = Duration.ofHours(24),
        dailyStartLimit = 10,
        dayZone = ZoneId.of("Asia/Seoul"),
    )
    private val t0 = Instant.parse("2026-12-05T03:00:00Z")

    // ───────────── REQ-ITV-03 꼬리 질문 ─────────────

    @Test
    fun `REQ-ITV-03 본 질문에 답하면 첫 번째 꼬리 질문을 만든다`() {
        rules.nextStep(answeredFollowUpIndex = 0, skipped = false, isLastMainQuestion = false) shouldBe NextStep.FOLLOW_UP
    }

    @Test
    fun `REQ-ITV-03 첫 번째 꼬리 질문에 답하면 두 번째 꼬리 질문을 만든다`() {
        rules.nextStep(answeredFollowUpIndex = 1, skipped = false, isLastMainQuestion = false) shouldBe NextStep.FOLLOW_UP
    }

    @Test
    fun `REQ-ITV-03 꼬리 질문은 질문당 최대 2회, 두 번째 꼬리 질문에 답하면 3회째는 만들지 않고 다음 질문으로 간다`() {
        rules.nextStep(answeredFollowUpIndex = 2, skipped = false, isLastMainQuestion = false) shouldBe NextStep.NEXT_QUESTION
    }

    @Test
    fun `REQ-ITV-03 REQ-ITV-07 마지막 질문의 두 번째 꼬리 질문에 답하면 면접을 끝낸다`() {
        rules.nextStep(answeredFollowUpIndex = 2, skipped = false, isLastMainQuestion = true) shouldBe NextStep.COMPLETE
        rules.nextStep(answeredFollowUpIndex = 1, skipped = false, isLastMainQuestion = true) shouldBe NextStep.FOLLOW_UP
    }

    @Test
    fun `REQ-ITV-02 REQ-ITV-03 건너뛴 답변에는 꼬리 질문을 만들지 않고 다음 질문으로 간다`() {
        rules.nextStep(answeredFollowUpIndex = 0, skipped = true, isLastMainQuestion = false) shouldBe NextStep.NEXT_QUESTION
        rules.nextStep(answeredFollowUpIndex = 0, skipped = true, isLastMainQuestion = true) shouldBe NextStep.COMPLETE
    }

    @Test
    fun `REQ-ITV-03 꼬리 질문 상한을 0으로 두면 꼬리 질문 없이 진행한다`() {
        rules.copy(maxFollowUps = 0).nextStep(0, skipped = false, isLastMainQuestion = false) shouldBe NextStep.NEXT_QUESTION
    }

    // ───────────── REQ-ITV-02 답변 길이 ─────────────

    @Test
    fun `REQ-ITV-02 답변은 3,000자까지 받고 3,001자는 거부한다`() {
        rules.answerViolation("가".repeat(3_000)).shouldBeNull()
        rules.answerViolation("가".repeat(3_001)).shouldNotBeNull()
    }

    @Test
    fun `REQ-ITV-02 이모지처럼 두 칸을 쓰는 문자도 한 글자로 센다`() {
        val supplementary = String(Character.toChars(0x1F600)) // 보조 평면 문자 하나 (UTF-16 두 칸)
        rules.answerViolation(supplementary.repeat(3_000)).shouldBeNull()
        rules.answerViolation(supplementary.repeat(3_001)).shouldNotBeNull()
    }

    @Test
    fun `REQ-ITV-02 빈 답변과 공백만 있는 답변은 건너뛰기다`() {
        rules.isSkip("") shouldBe true
        rules.isSkip("  \n\t ") shouldBe true
        rules.isSkip("네") shouldBe false
    }

    // ───────────── REQ-ITV-04 제한 시간 ─────────────

    @Test
    fun `REQ-ITV-04 제한 시간 정각까지의 제출은 정상이다`() {
        rules.isTimedOut(askedAt = t0, submittedAt = t0.plusSeconds(179)) shouldBe false
        rules.isTimedOut(askedAt = t0, submittedAt = t0.plusSeconds(180)) shouldBe false
    }

    @Test
    fun `REQ-ITV-04 180초에서 1ms라도 지나면 시간 초과다`() {
        rules.isTimedOut(askedAt = t0, submittedAt = t0.plusSeconds(180).plusMillis(1)) shouldBe true
    }

    @Test
    fun `REQ-ITV-04 남은 시간은 질문을 보여 준 시각부터 줄고 0 아래로 내려가지 않는다`() {
        rules.remaining(askedAt = t0, now = t0) shouldBe Duration.ofSeconds(180)
        rules.remaining(askedAt = t0, now = t0.plusSeconds(30)) shouldBe Duration.ofSeconds(150)
        rules.remaining(askedAt = t0, now = t0.plusSeconds(500)) shouldBe Duration.ZERO
    }

    // ───────────── REQ-ITV-06 만료 ─────────────

    @Test
    fun `REQ-ITV-06 마지막 활동 후 23시간 59분은 유지된다`() {
        rules.isExpired(lastActivityAt = t0, now = t0.plus(Duration.ofHours(23).plusMinutes(59))) shouldBe false
    }

    @Test
    fun `REQ-ITV-06 정확히 24시간은 유지되고 24시간을 넘기면 만료된다`() {
        rules.isExpired(lastActivityAt = t0, now = t0.plus(Duration.ofHours(24))) shouldBe false
        rules.isExpired(lastActivityAt = t0, now = t0.plus(Duration.ofHours(24)).plusMillis(1)) shouldBe true
    }

    // ───────────── REQ-CRD-04 포기, 만료 환불 ─────────────

    @Test
    fun `REQ-CRD-04 포기와 만료는 답변 0개일 때만 환불한다`() {
        rules.refundsOnUserEnd(answerCount = 0) shouldBe true
        rules.refundsOnUserEnd(answerCount = 1) shouldBe false
    }

    // ───────────── REQ-LLM-06 하루 시작 상한 ─────────────

    @Test
    fun `REQ-LLM-06 오늘 9회 시작했으면 10회째는 허용, 10회 시작했으면 11회째는 거부`() {
        rules.dailyLimitReached(startedToday = 9) shouldBe false
        rules.dailyLimitReached(startedToday = 10) shouldBe true
    }

    @Test
    fun `REQ-LLM-06 하루는 한국 시간 자정부터 다음 자정 전까지다`() {
        // 2026-12-05 23:59:59 KST = 14:59:59Z
        val window = rules.dayWindow(Instant.parse("2026-12-05T14:59:59Z"))
        window.start shouldBe Instant.parse("2026-12-04T15:00:00Z")
        window.endExclusive shouldBe Instant.parse("2026-12-05T15:00:00Z")

        // 2026-12-06 00:00:00 KST부터는 다음 날
        rules.dayWindow(Instant.parse("2026-12-05T15:00:00Z")).start shouldBe Instant.parse("2026-12-05T15:00:00Z")
    }

    // ───────────── 정책 값 검증 (Issue #50, 살아남은 변이 보강) ─────────────

    @Test
    fun `REQ-ITV-03 꼬리 질문 상한은 0까지 허용하고 음수는 거부한다`() {
        rules.copy(maxFollowUps = 0).maxFollowUps shouldBe 0
        shouldThrow<IllegalArgumentException> { rules.copy(maxFollowUps = -1) }
    }

    @Test
    fun `REQ-ITV-02 답변 최대 길이는 1자 이상이어야 한다`() {
        rules.copy(maxAnswerLength = 1).answerViolation("가").shouldBeNull()
        shouldThrow<IllegalArgumentException> { rules.copy(maxAnswerLength = 0) }
    }

    @Test
    fun `REQ-LLM-06 하루 시작 상한은 1회 이상이어야 한다`() {
        rules.copy(dailyStartLimit = 1).dailyLimitReached(startedToday = 1) shouldBe true
        shouldThrow<IllegalArgumentException> { rules.copy(dailyStartLimit = 0) }
    }

    @Test
    fun `REQ-ITV-02 길이를 넘으면 정책 값을 넣은 안내 문구를 돌려준다`() {
        rules.answerViolation("가".repeat(3_001)) shouldBe "답변은 3000자 이하여야 합니다"
        rules.copy(maxAnswerLength = 10).answerViolation("가".repeat(11)) shouldBe "답변은 10자 이하여야 합니다"
    }
}
