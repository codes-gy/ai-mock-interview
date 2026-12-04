package com.mockinterview.admin.application

import com.mockinterview.admin.domain.CostEstimator
import com.mockinterview.admin.domain.MetricsRange
import com.mockinterview.admin.domain.ModelPrice
import com.mockinterview.admin.domain.Rates
import com.mockinterview.admin.infra.AdminMetricsQueries
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 운영 대시보드 설정 (`app.admin`). 모델 단가의 출처와 확인 날짜는 application.yml 주석과 [pricingSource], [pricingCheckedOn] */
@ConfigurationProperties("app.admin")
data class AdminProperties(
    val metricsZone: ZoneId = ZoneId.of("Asia/Seoul"),
    val pricingSource: String = "",
    val pricingCheckedOn: LocalDate? = null,
    val pricing: Map<String, Price> = emptyMap(),
) {
    data class Price(val inputPerMillion: BigDecimal, val outputPerMillion: BigDecimal)

    fun prices(): Map<String, ModelPrice> = pricing.mapValues { ModelPrice(it.value.inputPerMillion, it.value.outputPerMillion) }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AdminProperties::class)
class AdminConfig

/** 하루치 지표 (REQ-ADM-01, 02, 03) */
data class DailyMetrics(
    val date: LocalDate,
    val signups: Long,
    val interviewsStarted: Long,
    val interviewsCompleted: Long,
    val interviewsFailed: Long,
    val llmCalls: Long,
    val llmFailures: Long,
    /** 실패 호출 비율 (%) */
    val llmErrorRatePercent: BigDecimal,
    val inputTokens: Long,
    val outputTokens: Long,
    val estimatedCostUsd: BigDecimal,
    val averageLatencyMs: BigDecimal,
    val injectionDetections: Long,
)

data class ModelUsage(val model: String, val calls: Long, val inputTokens: Long, val outputTokens: Long, val estimatedCostUsd: BigDecimal, val priced: Boolean)

data class PromptVersionScore(
    /** 채점 프롬프트 버전. LLM을 부르지 않은 평가(모두 건너뜀)와 기록 전 평가는 "none" */
    val promptVersion: String,
    val evaluations: Long,
    val averageTotalScore: BigDecimal,
)

data class SourceCount(val source: String, val count: Long)

data class AdminPurgeRun(val trigger: String, val startedAt: Instant, val finishedAt: Instant, val targetCount: Int, val deletedCount: Int)

data class PricingView(val model: String, val inputPerMillionUsd: BigDecimal, val outputPerMillionUsd: BigDecimal)

/**
 * 운영 지표 응답. 개인 식별 정보(이메일, 이름, 사용자 ID, 답변이나 공고 본문)는 넣지 않는다 (REQ-ADM-04).
 * 필드 목록은 통합 테스트가 고정한다.
 */
data class AdminMetricsView(
    val from: LocalDate,
    val to: LocalDate,
    val timeZone: String,
    val days: List<DailyMetrics>,
    /** 기간 합계 (비율과 평균은 기간 전체로 다시 계산) */
    val totals: DailyMetrics,
    val llmByModel: List<ModelUsage>,
    val promptVersionScores: List<PromptVersionScore>,
    val injectionBySource: List<SourceCount>,
    val purgeRuns: List<AdminPurgeRun>,
    val pricing: List<PricingView>,
    val pricingSource: String,
    val pricingCheckedOn: LocalDate?,
)

/** 운영 대시보드 (기획서 6.14절 REQ-ADM-01~04). 운영자만 부른다(`/api/admin` 아래 경로는 ADMIN만, SecurityConfig) */
@Service
class AdminMetricsService(
    private val queries: AdminMetricsQueries,
    private val properties: AdminProperties,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun metrics(from: LocalDate?, to: LocalDate?): AdminMetricsView {
        val range = try {
            MetricsRange.of(from, to, clock.instant(), properties.metricsZone)
        } catch (e: IllegalArgumentException) {
            throw BusinessException(ErrorCode.VALIDATION_FAILED, e.message ?: "기간이 올바르지 않습니다")
        }
        val zone = range.zone
        val start = range.startInclusive
        val end = range.endExclusive
        val prices = properties.prices()

        fun byDate(list: List<AdminMetricsQueries.DailyCount>) = list.associate { it.date to it.count }
        val signups = byDate(queries.signups(zone, start, end))
        val started = byDate(queries.interviewsStarted(zone, start, end))
        val completed = byDate(queries.interviewsCompleted(zone, start, end))
        val failed = byDate(queries.interviewsFailed(zone, start, end))
        val injections = byDate(queries.injectionDetections(zone, start, end))
        val llm = queries.llmDaily(zone, start, end)
        val llmByDate = llm.groupBy { it.date }

        val days = range.dates().map { date ->
            daily(date, signups[date] ?: 0, started[date] ?: 0, completed[date] ?: 0, failed[date] ?: 0, injections[date] ?: 0, llmByDate[date].orEmpty(), prices)
        }
        val totals = daily(
            range.to, days.sumOf { it.signups }, days.sumOf { it.interviewsStarted }, days.sumOf { it.interviewsCompleted },
            days.sumOf { it.interviewsFailed }, days.sumOf { it.injectionDetections }, llm, prices,
        )
        return AdminMetricsView(
            from = range.from,
            to = range.to,
            timeZone = zone.id,
            days = days,
            totals = totals,
            llmByModel = llm.groupBy { it.model ?: "unknown" }.map { (model, rows) ->
                val input = rows.sumOf { it.inputTokens }
                val output = rows.sumOf { it.outputTokens }
                ModelUsage(model, rows.sumOf { it.calls }, input, output, CostEstimator.cost(model, input, output, prices), CostEstimator.isPriced(model, prices))
            }.sortedByDescending { it.calls },
            promptVersionScores = queries.promptVersionScores(start, end).map { PromptVersionScore(it.promptVersion ?: "none", it.evaluations, it.averageScore) },
            injectionBySource = queries.injectionBySource(start, end).map { SourceCount(it.source, it.count) },
            purgeRuns = queries.purgeRuns(start, end).map { AdminPurgeRun(it.trigger, it.startedAt, it.finishedAt, it.targetCount, it.deletedCount) },
            pricing = prices.map { (model, p) -> PricingView(model, p.inputPerMillion, p.outputPerMillion) }.sortedBy { it.model },
            pricingSource = properties.pricingSource,
            pricingCheckedOn = properties.pricingCheckedOn,
        )
    }

    private fun daily(
        date: LocalDate, signups: Long, started: Long, completed: Long, failed: Long, injections: Long,
        llm: List<AdminMetricsQueries.LlmDaily>, prices: Map<String, ModelPrice>,
    ): DailyMetrics {
        val calls = llm.sumOf { it.calls }
        val failures = llm.sumOf { it.failures }
        return DailyMetrics(
            date = date,
            signups = signups,
            interviewsStarted = started,
            interviewsCompleted = completed,
            interviewsFailed = failed,
            llmCalls = calls,
            llmFailures = failures,
            llmErrorRatePercent = Rates.errorRatePercent(calls, failures),
            inputTokens = llm.sumOf { it.inputTokens },
            outputTokens = llm.sumOf { it.outputTokens },
            estimatedCostUsd = llm.fold(BigDecimal.ZERO.setScale(6)) { acc, r -> acc + CostEstimator.cost(r.model, r.inputTokens, r.outputTokens, prices) },
            averageLatencyMs = Rates.averageMillis(llm.sumOf { it.latencyMs }, calls),
            injectionDetections = injections,
        )
    }
}
