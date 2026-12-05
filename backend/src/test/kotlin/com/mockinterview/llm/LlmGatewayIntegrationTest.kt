package com.mockinterview.llm

import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmProperties
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.task.FollowUpQuestionInput
import com.mockinterview.llm.application.task.FollowUpQuestionTask
import com.mockinterview.llm.application.task.QuestionGenerationInput
import com.mockinterview.llm.application.task.QuestionGenerationTask
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.domain.LlmErrorType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.IntegrationTest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.OffsetDateTime

/**
 * 스프링 설정 그대로(LLM_PROVIDER=fake)에서 게이트웨이, 가짜 LLM, llm_call_logs 경로를 확인한다.
 * 시나리오는 가짜 LLM 빈을 주입받아 바꾼다.
 */
class LlmGatewayIntegrationTest : IntegrationTest() {

    @Autowired lateinit var gateway: LlmGateway
    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var properties: LlmProperties
    @Autowired lateinit var transactions: TransactionTemplate

    private val ctx = LlmCallContext(userId = 1L)
    private val followUp = FollowUpQuestionInput("문제 해결", "가장 어려웠던 장애는?", "새벽에 DB 커넥션이 고갈되어 풀 크기를 조정했습니다")

    @AfterEach
    fun resetFake() = fake.reset()

    private fun logs() = jdbc.queryForList("SELECT * FROM llm_call_logs ORDER BY id")

    @Test
    fun `REQ-LLM-01 기본 설정은 가짜 LLM이며 실제 모델 설정은 claude-opus-5-5다`() {
        properties.provider shouldBe LlmProperties.Provider.FAKE
        properties.model shouldBe "claude-opus-5-5"
        properties.timeout shouldBe Duration.ofSeconds(25)
        properties.maxRetries shouldBe 2
        properties.schemaRetries shouldBe 1

        gateway.execute(FollowUpQuestionTask, followUp, ctx).question.isNotBlank() shouldBe true
        fake.receivedRequests() shouldHaveSize 1
    }

    @Test
    fun `REQ-LLM-05 성공한 호출은 작업, 프롬프트 버전, 토큰, 지연 시간, 성공 여부와 함께 기록된다`() {
        gateway.execute(FollowUpQuestionTask, followUp, ctx)

        val row = logs().single()
        row["task"] shouldBe "FOLLOW_UP_QUESTION"
        row["prompt_version"] shouldBe FollowUpQuestionTask.promptVersion
        row["provider"] shouldBe "fake"
        ((row["input_tokens"] as Int) > 0) shouldBe true
        ((row["output_tokens"] as Int) > 0) shouldBe true
        row["latency_ms"] shouldBe 0L // MutableClock이 멈춰 있으므로
        row["success"] shouldBe true
        row["error_type"] shouldBe null
        (row["created_at"] as java.sql.Timestamp).toInstant() shouldBe DEFAULT_NOW
    }

    @Test
    fun `REQ-LLM-05 호출 기록에는 프롬프트나 답변 본문을 저장하는 열이 없다`() {
        gateway.execute(FollowUpQuestionTask, followUp, ctx)

        val columns = jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name = 'llm_call_logs'", String::class.java,
        )
        columns shouldContainExactlyInAnyOrder listOf(
            "id", "task", "prompt_version", "provider", "model", "input_tokens", "output_tokens",
            "latency_ms", "success", "error_type", "created_at",
        )
        logs().single().values.joinToString() shouldNotContain "커넥션"
    }

    @Test
    fun `REQ-LLM-02 timeout 시나리오는 3번 호출 모두 실패로 기록되고 LLM_UNAVAILABLE로 끝난다`() {
        fake.useScenario(FakeLlmScenario.TIMEOUT)

        shouldThrow<LlmUnavailableException> { gateway.execute(FollowUpQuestionTask, followUp, ctx) }.reason shouldBe LlmErrorType.TIMEOUT

        logs().map { it["error_type"] } shouldBe listOf("TIMEOUT", "TIMEOUT", "TIMEOUT")
        logs().all { it["success"] == false } shouldBe true
    }

    @Test
    fun `REQ-LLM-03 malformed-json 시나리오를 한 번만 주면 재요청으로 회복한다`() {
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON, times = 1)

        val output = gateway.execute(
            QuestionGenerationTask,
            QuestionGenerationInput("공고", listOf(CompetencyRef("문제 해결", "a"), CompetencyRef("협업", "b")), questionCount = 3),
            ctx,
        )

        output.questions shouldHaveSize 3
        logs().map { it["error_type"] } shouldBe listOf("SCHEMA_INVALID", null)
    }

    @Test
    fun `REQ-LLM-04 호출한 쪽 트랜잭션이 롤백되어도 실패 기록은 남는다`() {
        fake.useScenario(FakeLlmScenario.SERVER_ERROR)

        shouldThrow<LlmUnavailableException> {
            transactions.executeWithoutResult { gateway.execute(FollowUpQuestionTask, followUp, ctx) }
        }

        logs() shouldHaveSize 3
    }
}
