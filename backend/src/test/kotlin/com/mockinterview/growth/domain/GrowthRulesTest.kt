package com.mockinterview.growth.domain

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.Instant

/** 성장 추적 규칙 (기획서 6.15절 REQ-GRW-01, 02) */
class GrowthRulesTest {

    private val base = Instant.parse("2026-12-01T00:00:00Z")

    /** n번째 면접 (n이 클수록 최근) */
    private fun interview(n: Int, vararg scores: Pair<String, String>) =
        ScoredInterview(interviewId = n.toLong(), completedAt = base.plusSeconds(n * 3_600L), scores = scores.associate { it.first to BigDecimal(it.second) })

    // ───────────── REQ-GRW-02 약한 역량 ─────────────

    @Test
    fun `REQ-GRW-02 면접 기록이 0회면 약한 역량이 없다`() {
        GrowthRules.weakCompetencies(emptyList()).shouldBeEmpty()
    }

    @Test
    fun `REQ-GRW-02 면접 기록이 1회면 그 한 번의 점수로 판단한다`() {
        GrowthRules.weakCompetencies(listOf(interview(1, "협업" to "2.00", "기술" to "4.00"))) shouldBe
            listOf(WeakCompetency("협업", BigDecimal("2.00"), 1))
    }

    @Test
    fun `REQ-GRW-02 최근 3회 평균이 3점 미만인 역량만 약하다 - 평균은 소수 둘째 자리에서 반올림하고 정확히 3점은 약하지 않다`() {
        val history = listOf(
            interview(1, "협업" to "2.00", "기술" to "2.00", "문제" to "2.00"),
            interview(2, "협업" to "3.00", "기술" to "3.00", "문제" to "3.00"),
            interview(3, "협업" to "3.97", "기술" to "4.00", "문제" to "3.99"),
        )

        // 협업 8.97 / 3 = 2.99 (약함), 기술 9.00 / 3 = 3.00 (약하지 않음), 문제 8.99 / 3 = 2.9967, 반올림 3.00 (약하지 않음)
        GrowthRules.weakCompetencies(history) shouldBe listOf(WeakCompetency("협업", BigDecimal("2.99"), 3))
    }

    @Test
    fun `REQ-GRW-02 3회보다 오래된 면접은 보지 않는다`() {
        val history = listOf(
            interview(1, "협업" to "1.00"), // 오래된 기록: 넣으면 평균이 3 미만이 된다
            interview(2, "협업" to "3.00"),
            interview(3, "협업" to "3.00"),
            interview(4, "협업" to "3.00"),
        )

        GrowthRules.weakCompetencies(history).shouldBeEmpty()
    }

    @Test
    fun `REQ-GRW-02 역량별로 그 역량이 나온 최근 3회를 본다 (다른 공고라 역량이 없던 면접은 건너뛴다)`() {
        val history = listOf(
            interview(1, "협업" to "2.00"),
            interview(2, "기술" to "5.00"),
            interview(3, "기술" to "5.00"),
            interview(4, "기술" to "5.00"),
        )

        GrowthRules.weakCompetencies(history).map { it.name } shouldBe listOf("협업")
    }

    @Test
    fun `REQ-GRW-02 약한 역량은 평균이 낮은 순서이고 같으면 이름 순서다`() {
        val history = listOf(interview(1, "b" to "2.00", "a" to "2.00", "c" to "1.00", "d" to "3.00"))

        GrowthRules.weakCompetencies(history).map { it.name } shouldBe listOf("c", "a", "b")
    }

    @Test
    fun `REQ-GRW-02 역량 이름은 공백과 대소문자 차이를 무시하고 같은 역량으로 본다`() {
        val history = listOf(interview(1, "Problem  Solving" to "2.00"), interview(2, "problem solving" to "2.00"))

        val weak = GrowthRules.weakCompetencies(history).single()
        weak.name shouldBe "problem solving" // 가장 최근 이름
        weak.sampleCount shouldBe 2
    }
}
