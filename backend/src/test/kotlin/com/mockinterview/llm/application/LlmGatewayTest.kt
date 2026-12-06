package com.mockinterview.llm.application

import com.mockinterview.common.error.ErrorCode
import com.mockinterview.llm.application.ScriptedLlmClient.Fail
import com.mockinterview.llm.application.ScriptedLlmClient.Reply
import com.mockinterview.llm.application.pipeline.LlmInputFilter
import com.mockinterview.llm.application.pipeline.LlmOutputFilter
import com.mockinterview.llm.application.pipeline.OutputVerdict
import com.mockinterview.llm.application.task.AnswerScoringInput
import com.mockinterview.llm.application.task.AnswerScoringOutput
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.LlmDataSegment
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.application.task.ScoringQuestion
import com.mockinterview.llm.domain.LlmErrorType
import com.mockinterview.support.MutableClock
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import tools.jackson.databind.json.JsonMapper
import java.time.Duration

class LlmGatewayTest {

    private val clock = MutableClock()
    private val recorder = InMemoryRecorder()
    private val sleeper = RecordingSleeper()
    private val properties = LlmProperties()
    private val ctx = LlmCallContext(userId = 1L)

    private val input = AnswerScoringInput(
        competencies = listOf(CompetencyRef("문제 해결", "구조화")),
        questions = listOf(ScoringQuestion("문제 해결", "어려웠던 문제는?", "캐시를 도입해 응답 시간을 줄였습니다")),
    )

    private fun gateway(
        client: LlmClient,
        real: LlmClient? = null,
        inputFilters: List<LlmInputFilter> = emptyList(),
        outputFilters: List<LlmOutputFilter> = emptyList(),
    ) = LlmGateway(
        properties, LlmClientSelector(fake = client, real = real), inputFilters, outputFilters,
        recorder, clock, JsonMapper.builder().build(), sleeper,
    )

    private fun score(client: LlmClient, gateway: LlmGateway = gateway(client)): AnswerScoringOutput =
        gateway.execute(AnswerScoringTask, input, ctx)

    // ───────── REQ-LLM-01 공급자 추상화 ─────────

    @Test
    fun `REQ-LLM-01 실제 구현이 설정되어 있으면 실제 구현을, 없으면 가짜 구현을 호출한다`() {
        val fake = ScriptedLlmClient(Reply(validScoringJson()))
        val real = ScriptedLlmClient(Reply(validScoringJson()))

        gateway(fake, real).execute(AnswerScoringTask, input, ctx)
        real.requests shouldHaveSize 1
        fake.requests shouldHaveSize 0

        gateway(fake, real = null).execute(AnswerScoringTask, input, ctx)
        fake.requests shouldHaveSize 1
    }

    @Test
    fun `REQ-LLM-01 forceFake 호출은 실제 구현이 있어도 가짜 구현을 쓴다 (데모 계정)`() {
        val fake = ScriptedLlmClient(Reply(validScoringJson()))
        val real = ScriptedLlmClient()

        gateway(fake, real).execute(AnswerScoringTask, input, LlmCallContext(userId = 7L, forceFake = true))

        fake.requests shouldHaveSize 1
        real.requests shouldHaveSize 0
        recorder.records.single().provider shouldBe "scripted"
    }

    @Test
    fun `REQ-LLM-01 요청에 작업 종류, 프롬프트 버전, 작업별 effort와 출력 스키마가 담긴다`() {
        val client = ScriptedLlmClient(Reply(validScoringJson()))
        score(client)

        val request = client.requests.single()
        request.task shouldBe LlmTaskType.ANSWER_SCORING
        request.promptVersion shouldBe AnswerScoringTask.promptVersion
        request.effort shouldBe properties.settingsFor(LlmTaskType.ANSWER_SCORING).effort
        request.outputSchema shouldBe AnswerScoringTask.outputSchema.toJsonSchema()
        request.userPrompt shouldContain "<data name=\"qa_1\">"
        request.systemPrompt shouldNotContain "캐시를 도입해"
    }

    // ───────── REQ-LLM-02 타임아웃과 재시도 ─────────

    @ParameterizedTest
    @EnumSource(value = LlmErrorType::class, names = ["TIMEOUT", "RATE_LIMITED", "SERVER_ERROR"])
    fun `REQ-LLM-02 일시적 오류는 최대 2회 재시도하고 그 안에 성공하면 결과를 돌려준다`(type: LlmErrorType) {
        val client = ScriptedLlmClient(Fail(type), Fail(type), Reply(validScoringJson()))

        val output = score(client)

        output.scores.single().score shouldBe 4
        client.requests shouldHaveSize 3
    }

    @ParameterizedTest
    @EnumSource(value = LlmErrorType::class, names = ["TIMEOUT", "RATE_LIMITED", "SERVER_ERROR"])
    fun `REQ-LLM-02 일시적 오류가 3번 이어지면 3번째 호출 뒤 최종 실패한다`(type: LlmErrorType) {
        val client = ScriptedLlmClient(Fail(type), Fail(type), Fail(type), Reply(validScoringJson()))

        val e = shouldThrow<LlmUnavailableException> { score(client) }

        e.reason shouldBe type
        client.requests shouldHaveSize 3
    }

    @Test
    fun `REQ-LLM-02 재시도 사이에는 지수 백오프로 기다린다`() {
        val client = ScriptedLlmClient(Fail(LlmErrorType.SERVER_ERROR), Fail(LlmErrorType.SERVER_ERROR), Fail(LlmErrorType.SERVER_ERROR))

        shouldThrow<LlmUnavailableException> { score(client) }

        sleeper.sleeps shouldContainExactly listOf(500L, 1000L)
    }

    @ParameterizedTest
    @EnumSource(value = LlmErrorType::class, names = ["CLIENT_ERROR", "REFUSAL", "TRUNCATED"])
    fun `REQ-LLM-02 4xx(429 제외), 거절, 잘림은 재시도하지 않는다`(type: LlmErrorType) {
        val client = ScriptedLlmClient(Fail(type), Reply(validScoringJson()))

        val e = shouldThrow<LlmUnavailableException> { score(client) }

        e.reason shouldBe type
        client.requests shouldHaveSize 1
        sleeper.sleeps shouldHaveSize 0
    }

    @Test
    fun `REQ-LLM-02 호출당 타임아웃 기본값은 30초 제한 안이고 재시도는 2회다`() {
        properties.timeout shouldBe Duration.ofSeconds(25)
        (properties.timeout <= Duration.ofSeconds(30)) shouldBe true
        properties.maxRetries shouldBe 2
    }

    @Test
    fun `REQ-LLM-02 작업별 타임아웃이 없으면 요청에 기본 타임아웃을 싣는다`() {
        val client = ScriptedLlmClient(Reply(validScoringJson()))
        score(client)

        client.requests.single().timeout shouldBe Duration.ofSeconds(25)
    }

    @Test
    fun `REQ-LLM-02 채점처럼 작업별 타임아웃을 정하면 그 작업 요청에만 싣는다`() {
        val scoringOnly = LlmProperties(tasks = mapOf("answer-scoring" to LlmProperties.TaskSettings(timeout = Duration.ofSeconds(90))))
        val client = ScriptedLlmClient(Reply(validScoringJson()))
        val gateway = LlmGateway(
            scoringOnly, LlmClientSelector(fake = client, real = null), emptyList(), emptyList(),
            recorder, clock, JsonMapper.builder().build(), sleeper,
        )

        score(client, gateway)

        client.requests.single().timeout shouldBe Duration.ofSeconds(90)
        scoringOnly.timeoutFor(LlmTaskType.FOLLOW_UP_QUESTION) shouldBe Duration.ofSeconds(25)
    }

    @Test
    fun `REQ-LLM-02 작업별 타임아웃은 0보다 크고 3분 이하여야 시작할 수 있다`() {
        listOf(Duration.ZERO, Duration.ofSeconds(181)).forEach { bad ->
            shouldThrow<IllegalArgumentException> {
                LlmProperties(tasks = mapOf("answer-scoring" to LlmProperties.TaskSettings(timeout = bad)))
            }.message shouldContain "answer-scoring"
        }
        LlmProperties(tasks = mapOf("answer-scoring" to LlmProperties.TaskSettings(timeout = Duration.ofMinutes(3))))
            .timeoutFor(LlmTaskType.ANSWER_SCORING) shouldBe Duration.ofMinutes(3)
    }

    @Test
    fun `REQ-LLM-02 타임아웃을 30초 이상으로 설정하면 시작할 수 없다`() {
        shouldThrow<IllegalArgumentException> { LlmProperties(timeout = Duration.ofSeconds(30)) }
            .message shouldContain "30초"
    }

    // ───────── REQ-LLM-03 출력 스키마 검증 ─────────

    @Test
    fun `REQ-LLM-03 스키마 검증 실패 시 1회 재요청하고 두 번째가 맞으면 성공한다`() {
        val client = ScriptedLlmClient(Reply("{ 깨진 JSON"), Reply(validScoringJson()))

        score(client).scores.single().score shouldBe 4

        client.requests shouldHaveSize 2
    }

    @Test
    fun `REQ-LLM-03 재요청도 스키마를 통과하지 못하면 작업을 실패 처리하고 더 요청하지 않는다`() {
        val client = ScriptedLlmClient(Reply(validScoringJson(score = 6)), Reply(validScoringJson(score = 0)), Reply(validScoringJson()))

        val e = shouldThrow<LlmUnavailableException> { score(client) }

        e.reason shouldBe LlmErrorType.SCHEMA_INVALID
        client.requests shouldHaveSize 2
    }

    @Test
    fun `REQ-LLM-03 스키마는 맞지만 입력과 맞지 않는 출력(채점 누락)도 재요청한다`() {
        val client = ScriptedLlmClient(Reply(validScoringJson(count = 2)), Reply(validScoringJson(count = 1)))

        score(client)

        client.requests shouldHaveSize 2
        recorder.records.map { it.errorType } shouldContainExactly listOf(LlmErrorType.SCHEMA_INVALID, null)
    }

    @Test
    fun `REQ-LLM-03 재요청 안에서도 일시적 오류 재시도는 따로 적용된다`() {
        val client = ScriptedLlmClient(Reply("not json"), Fail(LlmErrorType.RATE_LIMITED), Reply(validScoringJson()))

        score(client)

        client.requests shouldHaveSize 3
    }

    // ───────── REQ-LLM-04 최종 실패 알림 ─────────

    @Test
    fun `REQ-LLM-04 최종 실패는 LLM_UNAVAILABLE 오류 코드의 예외로 알린다`() {
        val client = ScriptedLlmClient(Fail(LlmErrorType.CLIENT_ERROR))

        val e = shouldThrow<LlmUnavailableException> { score(client) }

        e.code shouldBe ErrorCode.LLM_UNAVAILABLE
        e.task shouldBe LlmTaskType.ANSWER_SCORING
        e.cause.shouldBeInstanceOf<LlmClientException>()
    }

    @Test
    fun `REQ-LLM-04 클라이언트가 예상하지 못한 예외를 던져도 기록 후 최종 실패로 알린다`() {
        val client = object : LlmClient {
            override val provider = "broken"
            override fun complete(request: LlmRequest): LlmResponse = throw IllegalStateException("버그")
        }

        shouldThrow<LlmUnavailableException> { score(client) }.reason shouldBe LlmErrorType.UNKNOWN
        recorder.records.single().errorType shouldBe LlmErrorType.UNKNOWN
    }

    // ───────── REQ-LLM-05 호출 기록 ─────────

    @Test
    fun `REQ-LLM-05 호출마다 작업, 프롬프트 버전, 토큰, 지연 시간, 성공 여부를 기록한다`() {
        val client = ScriptedLlmClient(
            Fail(LlmErrorType.TIMEOUT), Reply("{}", inputTokens = 5, outputTokens = 1), Reply(validScoringJson(), inputTokens = 120, outputTokens = 80),
            onCall = { clock.advance(Duration.ofMillis(1500)) },
        )

        score(client)

        recorder.records shouldHaveSize 3
        recorder.records.forEach {
            it.task shouldBe LlmTaskType.ANSWER_SCORING
            it.promptVersion shouldBe AnswerScoringTask.promptVersion
            it.provider shouldBe "scripted"
            it.latencyMs shouldBe 1500L
        }
        recorder.records.map { it.success } shouldContainExactly listOf(false, false, true)
        recorder.records.map { it.errorType } shouldContainExactly listOf(LlmErrorType.TIMEOUT, LlmErrorType.SCHEMA_INVALID, null)
        recorder.records.last().inputTokens shouldBe 120
        recorder.records.last().outputTokens shouldBe 80
        recorder.records.last().model shouldBe "scripted-model"
    }

    @Test
    fun `REQ-LLM-05 기록에 실패해도 LLM 작업은 성공한다`() {
        val failing = LlmCallRecorder { error("DB 장애") }
        val client = ScriptedLlmClient(Reply(validScoringJson()))
        val gateway = LlmGateway(
            properties, LlmClientSelector(client, null), emptyList(), emptyList(), failing, clock, JsonMapper.builder().build(), sleeper,
        )

        gateway.execute(AnswerScoringTask, input, ctx).scores shouldHaveSize 1
    }

    // ───────── 파이프라인 순서 (ADR-004, 아키텍처 3.3절) ─────────

    @Test
    fun `TECH 입력 필터는 순서대로 적용된 뒤 클라이언트를 부르고, 출력 필터는 검증 뒤에 순서대로 적용된다`() {
        val events = mutableListOf<String>()
        fun inputFilter(name: String, order: Int) = object : LlmInputFilter {
            override fun getOrder() = order
            override fun filter(task: LlmTaskType, data: List<LlmDataSegment>, context: LlmCallContext): List<LlmDataSegment> {
                events += name
                return data.map { it.copy(text = it.text.replace("캐시", name)) }
            }
        }
        fun outputFilter(name: String, order: Int) = object : LlmOutputFilter {
            override fun getOrder() = order
            override fun inspect(task: LlmTaskType, output: Any, rawText: String, context: LlmCallContext): OutputVerdict {
                events += name
                return OutputVerdict.Accept
            }
        }
        val client = ScriptedLlmClient(Reply(validScoringJson()), onCall = { events += "client" })

        // 등록 순서를 일부러 뒤섞어도 order 값대로 실행된다
        val gateway = gateway(
            client,
            inputFilters = listOf(inputFilter("injection", 200), inputFilter("masking", 100)),
            outputFilters = listOf(outputFilter("leak", 20), outputFilter("score", 10)),
        )
        gateway.execute(AnswerScoringTask, input, ctx)

        events shouldContainExactly listOf("masking", "injection", "client", "score", "leak")
        client.requests.single().userPrompt shouldContain "masking를 도입해"
        recorder.records shouldHaveSize 1
    }

    @Test
    fun `TECH 출력 필터가 거부하면 1회 재요청하고 또 거부하면 OUTPUT_REJECTED로 실패한다`() {
        val rejectAll = object : LlmOutputFilter {
            override fun getOrder() = 0
            override fun inspect(task: LlmTaskType, output: Any, rawText: String, context: LlmCallContext) =
                OutputVerdict.Reject("테스트 거부")
        }
        val client = ScriptedLlmClient(Reply(validScoringJson()), Reply(validScoringJson()))

        val e = shouldThrow<LlmUnavailableException> { gateway(client, outputFilters = listOf(rejectAll)).execute(AnswerScoringTask, input, ctx) }

        e.reason shouldBe LlmErrorType.OUTPUT_REJECTED
        client.requests shouldHaveSize 2
    }

    @Test
    fun `TECH 입력 필터가 받는 컨텍스트는 호출자가 넘긴 것이다`() {
        var seen: LlmCallContext? = null
        val filter = object : LlmInputFilter {
            override fun getOrder() = 0
            override fun filter(task: LlmTaskType, data: List<LlmDataSegment>, context: LlmCallContext): List<LlmDataSegment> {
                seen = context
                return data
            }
        }
        gateway(ScriptedLlmClient(Reply(validScoringJson())), inputFilters = listOf(filter)).execute(AnswerScoringTask, input, ctx)

        seen shouldBe ctx
    }
}
