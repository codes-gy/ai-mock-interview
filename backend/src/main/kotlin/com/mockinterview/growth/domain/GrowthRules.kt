package com.mockinterview.growth.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/** 평가가 끝난 면접 하나의 역량별 점수 (역량 이름에서 1–5점 평균) */
data class ScoredInterview(val interviewId: Long, val completedAt: Instant, val scores: Map<String, BigDecimal>)

/** 약한 역량. [average]는 최근 [sampleCount]회(최대 3회) 평균, 소수 둘째 자리 */
data class WeakCompetency(val name: String, val average: BigDecimal, val sampleCount: Int)

/**
 * 성장 추적 규칙 (기획서 6.15절 REQ-GRW-02). 순수 함수이고 변이 테스트 대상이다.
 *
 * - 역량별로 그 역량이 나온 최근 [WINDOW]회의 점수를 평균한다(공고가 달라 역량이 없던 면접은 건너뛴다)
 * - 평균을 소수 둘째 자리에서 HALF_UP 반올림하고, [THRESHOLD] 미만이면 약한 역량이다(정확히 3.00은 약하지 않다).
 *   화면에 보이는 평균과 판정이 어긋나지 않게 반올림한 값으로 판정한다
 * - 역량 이름은 앞뒤 공백, 연속 공백, 대소문자 차이를 무시하고 같은 역량으로 본다(가장 최근 이름으로 보여 준다)
 *
 * 질문 배분(이력서 규칙과의 우선순위)은 질문 세트 규칙 `jobposting.domain.QuestionSetPolicy.pickWeakCompetencies`가 정한다.
 */
object GrowthRules {
    const val WINDOW = 3
    val THRESHOLD: BigDecimal = BigDecimal("3")

    fun weakCompetencies(history: List<ScoredInterview>): List<WeakCompetency> {
        val newestFirst = history.sortedWith(compareByDescending<ScoredInterview> { it.completedAt }.thenByDescending { it.interviewId })
        data class Sample(val name: String, val score: BigDecimal)
        val samples = linkedMapOf<String, MutableList<Sample>>()
        newestFirst.forEach { interview ->
            interview.scores.forEach { (name, score) -> samples.getOrPut(key(name)) { mutableListOf() } += Sample(name, score) }
        }
        return samples.values.mapNotNull { list ->
            val recent = list.take(WINDOW)
            val average = recent.fold(BigDecimal.ZERO) { acc, s -> acc + s.score }.divide(BigDecimal(recent.size), 2, RoundingMode.HALF_UP)
            if (average < THRESHOLD) WeakCompetency(recent.first().name, average, recent.size) else null
        }.sortedWith(compareBy<WeakCompetency> { it.average }.thenBy { it.name })
    }

    private fun key(name: String) = name.trim().replace(Regex("\\s+"), " ").lowercase()
}
