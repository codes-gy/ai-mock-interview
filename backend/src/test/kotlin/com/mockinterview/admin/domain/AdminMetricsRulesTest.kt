package com.mockinterview.admin.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 운영 지표 계산 규칙 (기획서 6.14절 REQ-ADM-01, 02) */
class AdminMetricsRulesTest {

    private val prices = mapOf("claude-opus-5-5" to ModelPrice(BigDecimal("4"), BigDecimal("20")))
    private val seoul = ZoneId.of("Asia/Seoul")

    // ───────────── REQ-ADM-02 추정 비용 ─────────────

    @Test
    fun `REQ-ADM-02 추정 비용은 모델별 백만 토큰 단가로 입력과 출력을 따로 계산해 더한다`() {
        // 입력 50,000 x $4 / 1M = 0.2, 출력 15,000 x $20 / 1M = 0.3
        CostEstimator.cost("claude-opus-5-5", inputTokens = 50_000, outputTokens = 15_000, prices = prices) shouldBe BigDecimal("0.500000")
    }

    @Test
    fun `REQ-ADM-02 단가를 모르는 모델(가짜 LLM 등)은 0원으로 보고 따로 센다`() {
        CostEstimator.cost("fake", 1_000_000, 1_000_000, prices) shouldBe BigDecimal("0.000000")
        CostEstimator.cost(null, 1_000_000, 1_000_000, prices) shouldBe BigDecimal("0.000000")
        CostEstimator.isPriced("fake", prices) shouldBe false
        CostEstimator.isPriced("claude-opus-5-5", prices) shouldBe true
    }

    @Test
    fun `REQ-ADM-02 토큰 1개의 비용도 소수 여섯째 자리까지 남긴다`() {
        CostEstimator.cost("claude-opus-5-5", 1, 1, prices) shouldBe BigDecimal("0.000024")
    }

    // ───────────── REQ-ADM-02 오류율, 평균 지연 ─────────────

    @Test
    fun `REQ-ADM-02 오류율은 실패 호출 수를 전체 호출 수로 나눈 백분율이고 호출이 없으면 0이다`() {
        Rates.errorRatePercent(calls = 8, failures = 2) shouldBe BigDecimal("25.00")
        Rates.errorRatePercent(calls = 3, failures = 1) shouldBe BigDecimal("33.33")
        Rates.errorRatePercent(calls = 0, failures = 0) shouldBe BigDecimal("0.00")
    }

    @Test
    fun `REQ-ADM-02 평균 지연은 밀리초 합을 호출 수로 나누고 호출이 없으면 0이다`() {
        Rates.averageMillis(totalMillis = 1_001, calls = 2) shouldBe BigDecimal("500.5")
        Rates.averageMillis(totalMillis = 0, calls = 0) shouldBe BigDecimal("0.0")
    }

    // ───────────── REQ-ADM-01 기간과 날짜 ─────────────

    @Test
    fun `REQ-ADM-01 기간을 주지 않으면 오늘(한국 시간)까지 7일이다`() {
        val now = Instant.parse("2026-12-06T15:30:00Z") // 12-07 00:30 KST
        val range = MetricsRange.of(null, null, now, seoul)
        range.from shouldBe LocalDate.parse("2026-12-01")
        range.to shouldBe LocalDate.parse("2026-12-07")
        range.days shouldBe 7
    }

    @Test
    fun `REQ-ADM-01 기간은 시작과 끝 날짜를 포함하고 한국 시간 자정으로 자른다`() {
        val range = MetricsRange.of(LocalDate.parse("2026-12-05"), LocalDate.parse("2026-12-06"), Instant.EPOCH, seoul)
        range.startInclusive shouldBe Instant.parse("2026-12-04T15:00:00Z")
        range.endExclusive shouldBe Instant.parse("2026-12-06T15:00:00Z")
        range.dates() shouldBe listOf(LocalDate.parse("2026-12-05"), LocalDate.parse("2026-12-06"))
    }

    @Test
    fun `REQ-ADM-01 하루짜리 기간과 최대 92일은 받고 93일이나 거꾸로 된 기간은 거부한다`() {
        MetricsRange.of(LocalDate.parse("2026-12-05"), LocalDate.parse("2026-12-05"), Instant.EPOCH, seoul).days shouldBe 1
        MetricsRange.of(LocalDate.parse("2026-09-06"), LocalDate.parse("2026-12-06"), Instant.EPOCH, seoul).days shouldBe 92
        shouldThrow<IllegalArgumentException> { MetricsRange.of(LocalDate.parse("2026-09-05"), LocalDate.parse("2026-12-06"), Instant.EPOCH, seoul) }
        shouldThrow<IllegalArgumentException> { MetricsRange.of(LocalDate.parse("2026-12-06"), LocalDate.parse("2026-12-05"), Instant.EPOCH, seoul) }
    }

    @Test
    fun `REQ-ADM-01 끝 날짜만 주면 그날까지 7일, 시작 날짜만 주면 그날부터 7일이다`() {
        MetricsRange.of(null, LocalDate.parse("2026-12-06"), Instant.EPOCH, seoul).from shouldBe LocalDate.parse("2026-11-30")
        MetricsRange.of(LocalDate.parse("2026-12-01"), null, Instant.EPOCH, seoul).to shouldBe LocalDate.parse("2026-12-07")
    }
}
