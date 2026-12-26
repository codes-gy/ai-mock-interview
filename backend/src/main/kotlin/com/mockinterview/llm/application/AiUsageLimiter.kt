package com.mockinterview.llm.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** AI 사용량 상한 정책 값 (기획서 7장, REQ-LLM-08) */
@ConfigurationProperties("app.llm-usage")
data class AiUsageLimits(
    /** 사용자당 하루 분석 횟수 (공고 분석, 이력서 경험 추출, 부족 역량 분석을 합침) */
    val dailyAnalysisLimit: Int = 20,
    /** 서비스 전체의 하루 추정 비용 상한 (USD). 0이면 실제 LLM을 쓰는 새 작업을 모두 막는다 */
    val dailyCostLimitUsd: BigDecimal = BigDecimal(5),
    val zone: ZoneId = ZoneId.of("Asia/Seoul"),
) {
    init {
        require(dailyAnalysisLimit > 0) { "app.llm-usage.daily-analysis-limit는 1 이상이어야 합니다" }
        require(dailyCostLimitUsd.signum() >= 0) { "app.llm-usage.daily-cost-limit-usd는 0 이상이어야 합니다" }
    }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AiUsageLimits::class)
class AiUsageConfig

/** 실제 LLM 호출의 추정 비용 (USD). 단가를 가진 운영 모듈이 구현한다. LLM 모듈이 운영 모듈을 모르도록 방향을 뒤집는다 */
fun interface LlmCostReader {
    fun estimatedCostUsd(from: Instant, toExclusive: Instant): BigDecimal
}

/**
 * AI 사용량 상한 (REQ-LLM-08, ADR-019). 새 AI 작업을 받기 전에 부른다. 넘으면 429 `RATE_LIMITED`.
 *
 * - 서비스 전체 하루 추정 비용이 상한에 닿으면 새 분석과 면접 시작을 막는다. 이미 받은 작업과 진행 중인 면접은 끝까지 가므로
 *   실제 비용은 상한을 조금 넘을 수 있다.
 * - 분석 횟수는 공고나 이력서와 따로 저장해서, 지워도 줄지 않는다.
 * - 공용 데모 계정은 가짜 LLM만 쓰므로(REQ-AUTH-05) 두 상한을 받지 않는다.
 */
@Service
class AiUsageLimiter(
    private val limits: AiUsageLimits,
    private val costs: LlmCostReader,
    private val jdbc: JdbcTemplate,
    private val clock: Clock,
) {
    /** 서비스 전체 하루 비용이 상한에 닿았으면 429 */
    @Transactional(readOnly = true)
    fun requireBudget(user: CurrentUser) {
        if (user.isDemo) return
        val today = today()
        val spent = costs.estimatedCostUsd(startOf(today), startOf(today.plusDays(1)))
        // 비용이 0인 상태(가짜 LLM만 쓰는 환경 포함)는 상한이 0일 때만 막는다
        if (spent >= limits.dailyCostLimitUsd) throw BusinessException(ErrorCode.RATE_LIMITED, BUDGET_MESSAGE)
    }

    /** 분석을 더 할 수 있는지 세지 않고 확인한다. 외부 페이지 읽기처럼 오래 걸리는 준비를 하기 전에 부르고, 실제로 쓸 때 [consumeAnalysis]가 다시 확인한다 */
    @Transactional(readOnly = true)
    fun requireAnalysis(user: CurrentUser) {
        if (user.isDemo) return
        requireBudget(user)
        val used = jdbc.queryForList(
            "SELECT used FROM daily_analysis_usage WHERE user_id = ? AND usage_date = ?", Int::class.java, user.id, today(),
        ).firstOrNull() ?: 0
        if (used >= limits.dailyAnalysisLimit) throw analysisLimitReached()
    }

    /**
     * 분석 한 번을 쓴다. 비용이나 횟수 상한에 닿았으면 429이고 세지 않는다.
     * 부르는 쪽 트랜잭션에 참여하므로 저장이 실패해 롤백되면 횟수도 되돌아간다.
     */
    @Transactional
    fun consumeAnalysis(user: CurrentUser) {
        if (user.isDemo) return
        requireBudget(user)
        // 한 문장으로 확인하고 더해서, 동시에 요청해도 상한을 넘지 않는다. 상한에 닿았으면 바뀐 행이 0개다
        val updated = jdbc.update(
            """
            INSERT INTO daily_analysis_usage (user_id, usage_date, used) VALUES (?, ?, 1)
            ON CONFLICT (user_id, usage_date) DO UPDATE SET used = daily_analysis_usage.used + 1
            WHERE daily_analysis_usage.used < ?
            """.trimIndent(),
            user.id, today(), limits.dailyAnalysisLimit,
        )
        if (updated == 0) throw analysisLimitReached()
    }

    private fun analysisLimitReached() =
        BusinessException(ErrorCode.RATE_LIMITED, "AI 분석은 하루 ${limits.dailyAnalysisLimit}회까지 할 수 있습니다. 한국 시간 자정에 초기화됩니다")

    private fun today(): LocalDate = clock.instant().atZone(limits.zone).toLocalDate()

    private fun startOf(date: LocalDate): Instant = date.atStartOfDay(limits.zone).toInstant()

    private companion object {
        const val BUDGET_MESSAGE = "오늘 서비스에서 쓸 수 있는 AI 사용량을 모두 썼습니다. 한국 시간 자정 이후에 다시 이용해 주세요"
    }
}
