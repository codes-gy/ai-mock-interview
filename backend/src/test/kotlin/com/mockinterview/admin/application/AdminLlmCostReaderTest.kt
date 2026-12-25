package com.mockinterview.admin.application

import com.mockinterview.admin.infra.AdminMetricsQueries
import com.mockinterview.llm.application.LlmProperties
import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.string.shouldContain
import io.mockk.mockk
import org.junit.jupiter.api.Test
import java.math.BigDecimal

class AdminLlmCostReaderTest {
    private val queries = mockk<AdminMetricsQueries>()
    private val priced = AdminProperties(pricing = mapOf("claude-opus-5-5" to AdminProperties.Price(BigDecimal(4), BigDecimal(20))))

    @Test
    fun `REQ-LLM-08 실제 LLM인데 단가 표가 비어 있으면 비용 상한이 꺼지므로 시작할 때 실패한다`() {
        shouldThrow<IllegalStateException> {
            AdminLlmCostReader(queries, AdminProperties(), LlmProperties(provider = LlmProperties.Provider.REAL))
        }.message shouldContain "app.admin.pricing"
    }

    @Test
    fun `REQ-LLM-08 단가가 있거나 가짜 LLM이면 시작한다`() {
        shouldNotThrowAny {
            AdminLlmCostReader(queries, priced, LlmProperties(provider = LlmProperties.Provider.REAL))
            AdminLlmCostReader(queries, AdminProperties(), LlmProperties(provider = LlmProperties.Provider.FAKE))
        }
    }
}
