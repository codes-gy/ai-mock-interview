package com.mockinterview.evaluation.domain

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** 등급 (REQ-EVAL-03) */
enum class Grade { S, A, B, C, D }

/** 1–5 정수가 아닌 점수 (REQ-EVAL-01) */
class InvalidScoreException(val score: Int) :
    RuntimeException("점수 $score 은(는) ${ScoreCalculator.MIN_SCORE}–${ScoreCalculator.MAX_SCORE} 정수가 아닙니다")

/** 채점한 질문 하나. [score]가 null이면 건너뛴 질문이다 */
data class QuestionScoreInput(val competencyKey: String, val score: Int?)

/** 공고에서 추출한 역량의 가중치 (0–100) */
data class CompetencyWeight(val key: String, val weight: Int)

/** 역량별 결과. [average]는 그 역량 질문들의 1–5점 평균(소수 둘째 자리 반올림) */
data class CompetencyResult(val key: String, val weight: Int, val average: BigDecimal, val questionCount: Int)

data class ScoreResult(val total: BigDecimal, val grade: Grade, val competencies: List<CompetencyResult>)

/**
 * 총점과 등급 계산 (REQ-EVAL-02, 03). 순수 함수이고 변이 테스트 대상이다. LLM은 질문별 점수만 준다.
 *
 * 1. 건너뛴 질문은 1점으로 본다
 * 2. 역량별로 질문 점수를 평균한다 (질문이 없는 역량은 빠진다)
 * 3. 역량 평균을 가중치로 가중 평균한다. 가중치 합이 0이면 역량 평균의 단순 평균
 * 4. 1–5점을 (평균 - 1) / 4 x 100으로 0–100점에 놓는다 (모두 1점이면 0점, 모두 5점이면 100점)
 * 5. 소수 둘째 자리까지 HALF_UP으로 반올림하고, 반올림한 값으로 등급을 정한다 (89.995는 90.00이 되어 S)
 *
 * 중간 계산은 반올림하지 않는다(역량 평균 표시값만 반올림). 같은 입력이면 항상 같은 결과다.
 */
object ScoreCalculator {
    const val MIN_SCORE = 1
    const val MAX_SCORE = 5

    /** 건너뛴 질문의 점수 (REQ-EVAL-02) */
    const val SKIPPED_SCORE = MIN_SCORE

    private val S_MIN = BigDecimal("90")
    private val A_MIN = BigDecimal("75")
    private val B_MIN = BigDecimal("60")
    private val C_MIN = BigDecimal("40")
    private val HUNDRED = BigDecimal("100")
    private val MATH = MathContext.DECIMAL64
    private const val SCALE = 2

    fun requireValidScore(score: Int): Int {
        if (score < MIN_SCORE || score > MAX_SCORE) throw InvalidScoreException(score)
        return score
    }

    fun round(value: BigDecimal): BigDecimal = value.setScale(SCALE, RoundingMode.HALF_UP)

    fun grade(total: BigDecimal): Grade {
        require(total >= BigDecimal.ZERO && total <= HUNDRED) { "총점은 0–100이어야 합니다: $total" }
        return when {
            total >= S_MIN -> Grade.S
            total >= A_MIN -> Grade.A
            total >= B_MIN -> Grade.B
            total >= C_MIN -> Grade.C
            else -> Grade.D
        }
    }

    fun calculate(questions: List<QuestionScoreInput>, weights: List<CompetencyWeight>): ScoreResult {
        require(questions.isNotEmpty()) { "채점할 질문이 없습니다" }
        val weightOf = weights.associate { it.key to it.weight }

        val groups = questions.groupBy({ it.competencyKey }, { requireValidScore(it.score ?: SKIPPED_SCORE) })
        val averages = groups.map { (key, scores) ->
            key to BigDecimal(scores.sum()).divide(BigDecimal(scores.size), MATH)
        }

        val weightSum = averages.sumOf { (key, _) -> weightOf[key] ?: 0 }
        val mean = if (weightSum == 0) {
            averages.fold(BigDecimal.ZERO) { acc, (_, avg) -> acc + avg }.divide(BigDecimal(averages.size), MATH)
        } else {
            averages.fold(BigDecimal.ZERO) { acc, (key, avg) -> acc + avg.multiply(BigDecimal(weightOf[key] ?: 0)) }
                .divide(BigDecimal(weightSum), MATH)
        }

        val total = round(
            mean.subtract(BigDecimal(MIN_SCORE)).multiply(HUNDRED).divide(BigDecimal(MAX_SCORE - MIN_SCORE), MATH),
        )
        return ScoreResult(
            total = total,
            grade = grade(total),
            competencies = averages.map { (key, avg) -> CompetencyResult(key, weightOf[key] ?: 0, round(avg), groups.getValue(key).size) },
        )
    }
}
