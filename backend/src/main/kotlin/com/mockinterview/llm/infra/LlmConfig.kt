package com.mockinterview.llm.infra

import com.mockinterview.llm.application.InjectionEventRecorder
import com.mockinterview.llm.application.LlmCallRecorder
import com.mockinterview.llm.application.LlmClientSelector
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmProperties
import com.mockinterview.llm.application.Sleeper
import com.mockinterview.llm.application.pipeline.LlmInputFilter
import com.mockinterview.llm.application.pipeline.LlmOutputFilter
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * LLM 모듈 조립. `LLM_PROVIDER`(`app.llm.provider`)로 실제, 가짜 구현을 고른다 (REQ-LLM-01).
 * 가짜 LLM은 항상 만든다. `real`일 때도 데모 계정(`forceFake`)이 쓴다.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(LlmProperties::class)
class LlmConfig {

    @Bean
    fun fakeLlmClient(properties: LlmProperties, jsonMapper: JsonMapper) =
        FakeLlmClient(jsonMapper, FakeLlmScenario.of(properties.fake.scenario))

    @Bean
    fun llmClientSelector(properties: LlmProperties, fake: FakeLlmClient) =
        LlmClientSelector(fake = fake, real = realClient(properties))

    @Bean
    fun llmCallRecorder(jdbc: JdbcTemplate, transactionManager: PlatformTransactionManager): LlmCallRecorder =
        JdbcLlmCallRecorder(jdbc, transactionManager)

    @Bean
    fun injectionEventRecorder(jdbc: JdbcTemplate, transactionManager: PlatformTransactionManager): InjectionEventRecorder =
        JdbcInjectionEventRecorder(jdbc, transactionManager)

    @Bean
    fun llmGateway(
        properties: LlmProperties,
        selector: LlmClientSelector,
        inputFilters: List<LlmInputFilter>,
        outputFilters: List<LlmOutputFilter>,
        recorder: LlmCallRecorder,
        clock: Clock,
        jsonMapper: JsonMapper,
    ) = LlmGateway(properties, selector, inputFilters, outputFilters, recorder, clock, jsonMapper, Sleeper.THREAD)

    companion object {
        /** `real`인데 키가 없으면 시작 단계에서 바로 실패시킨다 (운영에서 첫 면접 때 알게 되는 것을 막는다). */
        fun realClient(properties: LlmProperties): ClaudeLlmClient? {
            if (properties.provider != LlmProperties.Provider.REAL) return null
            val apiKey = properties.apiKey?.takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("LLM_PROVIDER=real 이면 환경변수 ANTHROPIC_API_KEY가 필요합니다")
            return ClaudeLlmClient(apiKey, properties.model, properties.timeout, properties.baseUrl)
        }
    }
}
