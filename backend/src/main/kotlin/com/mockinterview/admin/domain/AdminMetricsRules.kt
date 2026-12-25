package com.mockinterview.admin.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** 모델 하나의 토큰 단가 (USD, 백만 토큰당) */
data class ModelPrice(val inputPerMillion: BigDecimal, val outputPerMillion: BigDecimal)

/**
 * LLM 추정 비용 (REQ-ADM-02). 단가는 설정(`app.admin.pricing`)에서 오고, 이 계산은 순수 함수다.
 * 단가를 모르는 모델(가짜 LLM 등)은 0원으로 보고, 화면은 단가 없는 호출 수를 따로 보여 준다.
 * 프롬프트 캐시 할인과 데이터 거주 배수는 반영하지 않는 추정값이다.
 */
object CostEstimator {
    private val MILLION = BigDecimal(1_000_000)
    private const val SCALE = 6

    fun isPriced(model: String?, prices: Map<String, ModelPrice>): Boolean = model != null && model in prices

    fun cost(model: String?, inputTokens: Long, outputTokens: Long, prices: Map<String, ModelPrice>): BigDecimal {
        val price = model?.let { prices[it] } ?: return BigDecimal.ZERO.setScale(SCALE)
        val total = price.inputPerMillion.multiply(BigDecimal(inputTokens)) + price.outputPerMillion.multiply(BigDecimal(outputTokens))
        return total.divide(MILLION, SCALE, RoundingMode.HALF_UP)
    }

    /**
     * 상한 계산용 비용 (REQ-LLM-08). 단가를 모르는 모델을 0원으로 보면 상한이 무력해지므로 설정된 단가 중 가장 비싼 값으로 센다.
     * 모델 이름이 단가 표와 다르게 기록되거나 실패해서 이름이 남지 않은 호출이 여기에 해당한다.
     */
    fun costForLimit(model: String?, inputTokens: Long, outputTokens: Long, prices: Map<String, ModelPrice>): BigDecimal {
        if (isPriced(model, prices)) return cost(model, inputTokens, outputTokens, prices)
        return prices.keys.maxOfOrNull { cost(it, inputTokens, outputTokens, prices) } ?: BigDecimal.ZERO.setScale(SCALE)
    }
}

/** 비율과 평균 (REQ-ADM-02) */
object Rates {
    fun errorRatePercent(calls: Long, failures: Long): BigDecimal =
        if (calls == 0L) BigDecimal.ZERO.setScale(2)
        else BigDecimal(failures * 100).divide(BigDecimal(calls), 2, RoundingMode.HALF_UP)

    fun averageMillis(totalMillis: Long, calls: Long): BigDecimal =
        if (calls == 0L) BigDecimal.ZERO.setScale(1)
        else BigDecimal(totalMillis).divide(BigDecimal(calls), 1, RoundingMode.HALF_UP)
}

/**
 * 지표 기간 (REQ-ADM-01). 날짜는 [zone](한국 시간) 기준이고 시작과 끝 날짜를 모두 포함한다.
 * 기간을 주지 않으면 오늘까지 7일, 한쪽만 주면 그 날짜에서 7일이다. 최대 [MAX_DAYS]일.
 */
data class MetricsRange(val from: LocalDate, val to: LocalDate, val zone: ZoneId) {
    init {
        require(!to.isBefore(from)) { "끝 날짜가 시작 날짜보다 앞입니다" }
        require(days <= MAX_DAYS) { "기간은 최대 ${MAX_DAYS}일입니다" }
    }

    val days: Int get() = (ChronoUnit.DAYS.between(from, to) + 1).toInt()

    val startInclusive: Instant get() = from.atStartOfDay(zone).toInstant()

    val endExclusive: Instant get() = to.plusDays(1).atStartOfDay(zone).toInstant()

    fun dates(): List<LocalDate> = (0 until days).map { from.plusDays(it.toLong()) }

    companion object {
        const val DEFAULT_DAYS = 7
        const val MAX_DAYS = 92

        fun of(from: LocalDate?, to: LocalDate?, now: Instant, zone: ZoneId): MetricsRange {
            val span = (DEFAULT_DAYS - 1).toLong()
            return when {
                from != null && to != null -> MetricsRange(from, to, zone)
                from != null -> MetricsRange(from, from.plusDays(span), zone)
                to != null -> MetricsRange(to.minusDays(span), to, zone)
                else -> now.atZone(zone).toLocalDate().let { MetricsRange(it.minusDays(span), it, zone) }
            }
        }
    }
}
