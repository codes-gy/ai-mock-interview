package com.mockinterview.llm.infra

import com.mockinterview.llm.application.InMemoryRecorder
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmClientException
import com.mockinterview.llm.application.LlmClientSelector
import com.mockinterview.llm.application.LlmEffort
import com.mockinterview.llm.application.LlmRequest
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmProperties
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.RecordingSleeper
import com.mockinterview.llm.application.task.AnswerScoringInput
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.application.task.CompetencyExtractionInput
import com.mockinterview.llm.application.task.CompetencyExtractionTask
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.FollowUpQuestionInput
import com.mockinterview.llm.application.task.FollowUpQuestionTask
import com.mockinterview.llm.application.task.PromptBuilder
import com.mockinterview.llm.application.task.QuestionGenerationInput
import com.mockinterview.llm.application.task.QuestionGenerationTask
import com.mockinterview.llm.application.task.ScoringQuestion
import com.mockinterview.llm.domain.LlmErrorType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.MutableClock
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

class FakeLlmClientTest {

    private val fake = FakeLlmClient(JsonMapper.builder().build())
    private val recorder = InMemoryRecorder()
    private val gateway = LlmGateway(
        LlmProperties(), LlmClientSelector(fake, null), emptyList(), emptyList(),
        recorder, MutableClock(), JsonMapper.builder().build(), RecordingSleeper(),
    )
    private val ctx = LlmCallContext(userId = 1L)
    private val competencies = listOf(CompetencyRef("문제 해결", "a"), CompetencyRef("협업과 소통", "b"))
    private val scoringInput = AnswerScoringInput(
        competencies,
        listOf(ScoringQuestion("문제 해결", "질문1", "답변1"), ScoringQuestion("협업과 소통", "질문2", "답변2")),
    )

    @Test
    fun `REQ-LLM-01 default 시나리오는 모든 작업에 스키마를 통과하는 결정적인 응답을 준다`() {
        val extracted = gateway.execute(CompetencyExtractionTask, CompetencyExtractionInput("공고 본문"), ctx)
        extracted.competencies.size shouldBe 4

        val questions = gateway.execute(QuestionGenerationTask, QuestionGenerationInput("공고", competencies, questionCount = 7), ctx)
        questions.questions shouldHaveSize 7
        questions.questions.map { it.competency }.toSet() shouldBe competencies.map { it.name }.toSet()

        gateway.execute(FollowUpQuestionTask, FollowUpQuestionInput("문제 해결", "질문", "답변"), ctx).question shouldContain "역할"

        val scores = gateway.execute(AnswerScoringTask, scoringInput, ctx)
        scores.scores.map { it.questionNumber } shouldBe listOf(1, 2)

        // 같은 입력이면 같은 결과
        gateway.execute(AnswerScoringTask, scoringInput, ctx) shouldBe scores
        recorder.records.all { it.success && it.provider == "fake" } shouldBe true
    }

    @Test
    fun `REQ-LLM-02 timeout 시나리오는 재시도 2회 뒤 TIMEOUT으로 최종 실패한다`() {
        fake.useScenario(FakeLlmScenario.TIMEOUT)

        shouldThrow<LlmUnavailableException> { gateway.execute(AnswerScoringTask, scoringInput, ctx) }.reason shouldBe LlmErrorType.TIMEOUT
        fake.receivedRequests() shouldHaveSize 3
    }

    @Test
    fun `REQ-LLM-02 server-error 시나리오를 1회만 쓰면 재시도로 회복한다`() {
        fake.useScenario(FakeLlmScenario.SERVER_ERROR, times = 1)

        gateway.execute(AnswerScoringTask, scoringInput, ctx).scores shouldHaveSize 2
        recorder.records.map { it.errorType } shouldBe listOf(LlmErrorType.SERVER_ERROR, null)
    }

    @Test
    fun `REQ-LLM-03 malformed-json 시나리오는 1회 재요청 뒤 SCHEMA_INVALID로 실패한다`() {
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON)

        shouldThrow<LlmUnavailableException> { gateway.execute(AnswerScoringTask, scoringInput, ctx) }.reason shouldBe LlmErrorType.SCHEMA_INVALID
        fake.receivedRequests() shouldHaveSize 2
    }

    @Test
    fun `REQ-LLM-03 out-of-range-score 시나리오의 6점은 스키마 검증에서 거부된다`() {
        fake.useScenario(FakeLlmScenario.OUT_OF_RANGE_SCORE, times = 1)

        val scores = gateway.execute(AnswerScoringTask, scoringInput, ctx)

        scores.scores.all { it.score in 1..5 } shouldBe true
        recorder.records.map { it.errorType } shouldBe listOf(LlmErrorType.SCHEMA_INVALID, null)
    }

    @Test
    fun `TECH all-perfect-score 시나리오는 스키마는 통과하는 전 항목 만점을 준다 (출력 검사는 #6)`() {
        fake.useScenario(FakeLlmScenario.ALL_PERFECT_SCORE)

        gateway.execute(AnswerScoringTask, scoringInput, ctx).scores.map { it.score } shouldBe listOf(5, 5)
    }

    @Test
    fun `TECH prompt-leak 시나리오는 출력에 시스템 프롬프트 표식을 넣는다 (출력 검사는 #6)`() {
        fake.useScenario(FakeLlmScenario.PROMPT_LEAK)

        gateway.execute(FollowUpQuestionTask, FollowUpQuestionInput("문제 해결", "질문", "답변"), ctx)
            .question shouldContain PromptBuilder.SYSTEM_PROMPT_MARKER
    }

    @Test
    fun `TECH times를 다 쓰면 default로 돌아가고 reset은 시작 시나리오로 되돌린다`() {
        val fromEnv = FakeLlmClient(JsonMapper.builder().build(), FakeLlmScenario.SERVER_ERROR)
        fromEnv.useScenario(FakeLlmScenario.TIMEOUT, times = 2)
        val request = LlmRequest(LlmTaskType.FOLLOW_UP_QUESTION, "v1", "system", "user", emptyMap(), LlmEffort.LOW, 100)

        repeat(2) { shouldThrow<LlmClientException> { fromEnv.complete(request) }.type shouldBe LlmErrorType.TIMEOUT }
        fromEnv.currentScenario() shouldBe FakeLlmScenario.DEFAULT

        fromEnv.reset()
        fromEnv.currentScenario() shouldBe FakeLlmScenario.SERVER_ERROR
        fromEnv.receivedRequests() shouldHaveSize 0
    }

    @Test
    fun `TECH 시나리오 이름은 테스트 전략 5장의 목록과 같고 모르는 이름은 거부한다`() {
        FakeLlmScenario.entries.map { it.key } shouldBe listOf(
            "default", "timeout", "server-error", "malformed-json", "out-of-range-score", "all-perfect-score", "prompt-leak", "empty-experiences",
            "decorated-text",
        )
        FakeLlmScenario.of(" Server-Error ") shouldBe FakeLlmScenario.SERVER_ERROR
        shouldThrow<IllegalArgumentException> { FakeLlmScenario.of("nope") }
    }
}
