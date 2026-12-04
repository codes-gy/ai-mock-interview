package com.mockinterview.growth.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.evaluation.application.EvaluationService
import com.mockinterview.evaluation.domain.Grade
import com.mockinterview.growth.domain.GrowthRules
import com.mockinterview.growth.domain.ScoredInterview
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.time.Instant

data class CompetencyPoint(val competencyName: String, val score: BigDecimal)

/** 면접 한 회차 (오래된 것부터 1회차) */
data class GrowthSession(
    val round: Int,
    val interviewId: Long,
    val completedAt: Instant,
    val totalScore: BigDecimal,
    val grade: Grade,
    val competencyScores: List<CompetencyPoint>,
)

/** 역량 하나의 회차별 점수 (그 역량이 나온 회차만) */
data class CompetencyTrend(val competencyName: String, val points: List<TrendPoint>)

data class TrendPoint(val round: Int, val score: BigDecimal)

data class WeakCompetencyView(
    val competencyName: String,
    /** 최근 최대 3회 평균 (1–5, 소수 둘째 자리) */
    val average: BigDecimal,
    val sampleCount: Int,
)

data class GrowthView(
    val sessions: List<GrowthSession>,
    val competencyTrends: List<CompetencyTrend>,
    /** 최근 3회 평균이 3점 미만인 역량, 약한 순서. 다음 면접 질문에 우선 들어간다 */
    val weakCompetencies: List<WeakCompetencyView>,
    val weakThreshold: BigDecimal,
    val window: Int,
)

/** 성장 추적 (기획서 6.15절 REQ-GRW-01, 02). 평가가 끝난(EVALUATED) 면접만 본다 */
@Service
class GrowthService(private val evaluations: EvaluationService) {

    fun growth(user: CurrentUser): GrowthView {
        val history = evaluations.evaluatedHistory(user.id)
        val sessions = history.mapIndexed { i, h ->
            GrowthSession(i + 1, h.interviewId, h.completedAt, h.totalScore, h.grade, h.competencyScores.map { CompetencyPoint(it.competencyName, it.score) })
        }
        val trends = sessions.flatMap { s -> s.competencyScores.map { it.competencyName to TrendPoint(s.round, it.score) } }
            .groupBy({ it.first }, { it.second })
            .map { (name, points) -> CompetencyTrend(name, points) }
        return GrowthView(
            sessions = sessions,
            competencyTrends = trends,
            weakCompetencies = weak(history).map { WeakCompetencyView(it.name, it.average, it.sampleCount) },
            weakThreshold = GrowthRules.THRESHOLD,
            window = GrowthRules.WINDOW,
        )
    }

    /** 다음 면접 질문에 우선 넣을 약한 역량 이름, 약한 순서 (REQ-GRW-02). 면접 시작의 질문 생성 작업이 부른다 */
    fun weakCompetencyNames(userId: Long): List<String> = weak(evaluations.evaluatedHistory(userId)).map { it.name }

    private fun weak(history: List<com.mockinterview.evaluation.application.EvaluatedInterviewScores>) =
        GrowthRules.weakCompetencies(history.map { h -> ScoredInterview(h.interviewId, h.completedAt, h.competencyScores.associate { it.competencyName to it.score }) })
}
