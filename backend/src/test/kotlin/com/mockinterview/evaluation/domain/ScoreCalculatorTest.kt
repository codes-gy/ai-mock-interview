package com.mockinterview.evaluation.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal

/**
 * 총점과 등급 (REQ-EVAL-01~03). 우리 코드에서 계산한다(LLM에 맡기지 않음).
 * 환산: 1–5점 평균을 (평균 - 1) / 4 x 100으로 0–100점에 놓고, 소수 둘째 자리에서 반올림(HALF_UP)한 값으로 등급을 정한다.
 */
class ScoreCalculatorTest {

    private fun q(competency: String, score: Int?) = QuestionScoreInput(competency, score)
    private fun c(key: String, weight: Int) = CompetencyWeight(key, weight)

    // ───────────── REQ-EVAL-03 등급 경계 ─────────────

    @ParameterizedTest(name = "{0}점은 {1}")
    @CsvSource(
        "100.00, S", "90.00, S", "89.99, A",
        "75.00, A", "74.99, B",
        "60.00, B", "59.99, C",
        "40.00, C", "39.99, D",
        "0.00, D",
    )
    fun `REQ-EVAL-03 90 이상 S, 75 이상 A, 60 이상 B, 40 이상 C, 그 미만 D이고 경계값은 위 등급에 포함된다`(total: String, grade: Grade) {
        ScoreCalculator.grade(BigDecimal(total)) shouldBe grade
    }

    @Test
    fun `REQ-EVAL-03 반올림한 총점으로 등급을 정한다 - 89_995는 90_00이 되어 S, 89_994는 89_99로 A`() {
        ScoreCalculator.round(BigDecimal("89.995")) shouldBe BigDecimal("90.00")
        ScoreCalculator.grade(ScoreCalculator.round(BigDecimal("89.995"))) shouldBe Grade.S
        ScoreCalculator.round(BigDecimal("89.994")) shouldBe BigDecimal("89.99")
        ScoreCalculator.grade(ScoreCalculator.round(BigDecimal("89.994"))) shouldBe Grade.A
    }

    @Test
    fun `REQ-EVAL-03 0점 미만이나 100점 초과는 총점이 아니다`() {
        shouldThrow<IllegalArgumentException> { ScoreCalculator.grade(BigDecimal("-0.01")) }
        shouldThrow<IllegalArgumentException> { ScoreCalculator.grade(BigDecimal("100.01")) }
    }

    // ───────────── REQ-EVAL-02 총점 ─────────────

    @Test
    fun `REQ-EVAL-02 역량 가중치로 가중 평균해 0–100으로 환산한다`() {
        // 문제 해결(가중치 30): 5, 3, 평균 4 / 협업(가중치 10): 2
        // 가중 평균 = (30 x 4 + 10 x 2) / 40 = 3.5, (3.5 - 1) / 4 x 100 = 62.5
        val result = ScoreCalculator.calculate(
            listOf(q("문제 해결", 5), q("문제 해결", 3), q("협업", 2)),
            listOf(c("문제 해결", 30), c("협업", 10)),
        )

        result.total shouldBe BigDecimal("62.50")
        result.grade shouldBe Grade.B
        result.competencies.map { it.key to it.average } shouldBe listOf("문제 해결" to BigDecimal("4.00"), "협업" to BigDecimal("2.00"))
        result.competencies.map { it.questionCount } shouldBe listOf(2, 1)
    }

    @Test
    fun `REQ-EVAL-02 모두 5점이면 100점, 모두 1점이면 0점`() {
        ScoreCalculator.calculate(listOf(q("a", 5), q("b", 5)), listOf(c("a", 50), c("b", 50))).total shouldBe BigDecimal("100.00")
        ScoreCalculator.calculate(listOf(q("a", 1), q("b", 1)), listOf(c("a", 50), c("b", 50))).total shouldBe BigDecimal("0.00")
    }

    @Test
    fun `REQ-EVAL-02 건너뛴 질문은 1점으로 계산한다`() {
        // a: 5와 건너뜀(1), 평균 3, 50점
        val result = ScoreCalculator.calculate(listOf(q("a", 5), q("a", null)), listOf(c("a", 10)))

        result.total shouldBe BigDecimal("50.00")
        result.competencies.single().average shouldBe BigDecimal("3.00")
    }

    @Test
    fun `REQ-EVAL-02 질문을 모두 건너뛰면 0점 D`() {
        val result = ScoreCalculator.calculate(listOf(q("a", null), q("b", null), q("c", null)), listOf(c("a", 30), c("b", 30), c("c", 40)))

        result.total shouldBe BigDecimal("0.00")
        result.grade shouldBe Grade.D
    }

    @Test
    fun `REQ-EVAL-02 가중치 합이 0이면 역량별 평균의 단순 평균`() {
        // a 평균 5, b 평균 1, 단순 평균 3, 50점 (가중치를 쓰면 0으로 나누게 된다)
        val result = ScoreCalculator.calculate(listOf(q("a", 5), q("a", 5), q("b", 1)), listOf(c("a", 0), c("b", 0)))

        result.total shouldBe BigDecimal("50.00")
    }

    @Test
    fun `REQ-EVAL-02 역량이 하나면 그 역량의 평균이 곧 총점이다`() {
        ScoreCalculator.calculate(listOf(q("a", 4), q("a", 3), q("a", 4)), listOf(c("a", 25))).total shouldBe BigDecimal("66.67")
    }

    @Test
    fun `REQ-EVAL-02 질문이 없는 역량은 가중치 계산에서 빠진다`() {
        // b는 질문이 없으므로 가중치 90이 있어도 a만으로 계산
        ScoreCalculator.calculate(listOf(q("a", 5)), listOf(c("a", 10), c("b", 90))).total shouldBe BigDecimal("100.00")
    }

    @Test
    fun `REQ-EVAL-02 가중치 정보가 없는 역량은 가중치 0으로 본다`() {
        // a(가중치 10) 평균 5, x(정보 없음, 0) 평균 1, 가중 평균 5, 100점
        ScoreCalculator.calculate(listOf(q("a", 5), q("x", 1)), listOf(c("a", 10))).total shouldBe BigDecimal("100.00")
    }

    @Test
    fun `REQ-EVAL-02 채점할 질문이 없으면 계산하지 않는다`() {
        shouldThrow<IllegalArgumentException> { ScoreCalculator.calculate(emptyList(), listOf(c("a", 10))) }
    }

    // ───────────── REQ-EVAL-01 점수 범위 ─────────────

    @ParameterizedTest(name = "{0}점 거부")
    @ValueSource(ints = [0, 6, -1, 100])
    fun `REQ-EVAL-01 1–5 밖의 점수는 받지 않는다`(score: Int) {
        shouldThrow<InvalidScoreException> { ScoreCalculator.calculate(listOf(q("a", score)), listOf(c("a", 10))) }
    }

    @ParameterizedTest(name = "{0}점 허용")
    @ValueSource(ints = [1, 2, 3, 4, 5])
    fun `REQ-EVAL-01 1–5 정수는 받는다`(score: Int) {
        ScoreCalculator.requireValidScore(score) shouldBe score
    }
}
