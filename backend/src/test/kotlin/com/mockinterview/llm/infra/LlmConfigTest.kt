package com.mockinterview.llm.infra

import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmClientSelector
import com.mockinterview.llm.application.LlmProperties
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource
import com.mockinterview.llm.infra.fake.FakeLlmClient
import tools.jackson.databind.json.JsonMapper

class LlmConfigTest {

    private fun bind(vararg pairs: Pair<String, String>): LlmProperties =
        Binder(MapConfigurationPropertySource(pairs.toMap())).bindOrCreate("app.llm", LlmProperties::class.java)

    @Test
    fun `REQ-LLM-01 LLM_PROVIDER=fake면 실제 클라이언트를 만들지 않는다`() {
        LlmConfig.realClient(bind("app.llm.provider" to "fake")) shouldBe null
    }

    @Test
    fun `REQ-LLM-01 LLM_PROVIDER=real이면 Claude 클라이언트를 만든다`() {
        LlmConfig.realClient(bind("app.llm.provider" to "real", "app.llm.api-key" to "sk-ant-test-not-a-real-key"))
            .shouldBeInstanceOf<ClaudeLlmClient>()
    }

    @Test
    fun `REQ-LLM-01 LLM_PROVIDER=real인데 ANTHROPIC_API_KEY가 없으면 시작할 때 실패한다`() {
        listOf("", "   ").forEach { key ->
            shouldThrow<IllegalStateException> {
                LlmConfig.realClient(bind("app.llm.provider" to "real", "app.llm.api-key" to key))
            }.message shouldContain "ANTHROPIC_API_KEY"
        }
        shouldThrow<IllegalStateException> { LlmConfig.realClient(bind("app.llm.provider" to "real")) }
    }

    @Test
    fun `REQ-LLM-01 real 설정에서도 forceFake 호출은 가짜 클라이언트로 간다`() {
        val fake = FakeLlmClient(JsonMapper.builder().build())
        val real = LlmConfig.realClient(bind("app.llm.provider" to "real", "app.llm.api-key" to "sk-ant-test-not-a-real-key"))
        val selector = LlmClientSelector(fake, real)

        selector.select(LlmCallContext(userId = 1L)).shouldBeInstanceOf<ClaudeLlmClient>()
        selector.select(LlmCallContext(userId = 1L, forceFake = true)) shouldBe fake
    }

    @Test
    fun `REQ-LLM-02 작업별 타임아웃을 설정에서 읽고 없는 작업은 기본값을 쓴다`() {
        val properties = bind("app.llm.tasks.answer-scoring.timeout" to "90s")
        properties.timeoutFor(com.mockinterview.llm.application.task.LlmTaskType.ANSWER_SCORING) shouldBe java.time.Duration.ofSeconds(90)
        properties.timeoutFor(com.mockinterview.llm.application.task.LlmTaskType.QUESTION_GENERATION) shouldBe java.time.Duration.ofSeconds(25)
    }

    @Test
    fun `REQ-LLM-02 작업별 effort와 max-tokens를 설정에서 읽는다`() {
        val properties = bind(
            "app.llm.tasks.follow-up-question.effort" to "low",
            "app.llm.tasks.follow-up-question.max-tokens" to "4000",
        )
        properties.settingsFor(com.mockinterview.llm.application.task.LlmTaskType.FOLLOW_UP_QUESTION).effort.wireValue shouldBe "low"
        properties.settingsFor(com.mockinterview.llm.application.task.LlmTaskType.FOLLOW_UP_QUESTION).maxTokens shouldBe 4000
        properties.model shouldBe "claude-opus-5-5"
    }
}
