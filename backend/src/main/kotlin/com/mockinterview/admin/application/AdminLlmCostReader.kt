package com.mockinterview.admin.application

import com.mockinterview.admin.domain.CostEstimator
import com.mockinterview.admin.infra.AdminMetricsQueries
import com.mockinterview.llm.application.LlmCostReader
import com.mockinterview.llm.application.LlmProperties
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.time.Instant

/** 운영 대시보드와 같은 단가(`app.admin.pricing`)로 실제 LLM 비용을 추정한다 (REQ-LLM-08) */
@Component
class AdminLlmCostReader(
    private val queries: AdminMetricsQueries,
    private val properties: AdminProperties,
    llm: LlmProperties,
) : LlmCostReader {
    init {
        check(llm.provider != LlmProperties.Provider.REAL || properties.pricing.isNotEmpty()) {
            "LLM_PROVIDER=real 이면 app.admin.pricing에 단가가 있어야 합니다. 없으면 하루 비용 상한이 동작하지 않습니다"
        }
    }

    override fun estimatedCostUsd(from: Instant, toExclusive: Instant): BigDecimal {
        val prices = properties.prices()
        return queries.realLlmTokens(from, toExclusive).fold(BigDecimal.ZERO) { sum, it ->
            sum + CostEstimator.costForLimit(it.model, it.inputTokens, it.outputTokens, prices)
        }
    }
}
