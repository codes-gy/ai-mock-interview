package com.mockinterview.evaluation.application

import com.mockinterview.analysis.application.AnswerMetricsService
import com.mockinterview.analysis.application.AnswerMetricsSummaryView
import com.mockinterview.analysis.application.AnswerMetricsView
import com.mockinterview.analysis.application.AnswerText
import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.evaluation.domain.EvaluationStatus
import com.mockinterview.evaluation.domain.Grade
import com.mockinterview.evaluation.infra.EvaluationRepository
import com.mockinterview.interview.application.InterviewEvaluationPort
import com.mockinterview.llm.application.LlmCallContext
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant

data class CompetencyScoreView(
    val competencyName: String,
    /** 공고에서 추출한 가중치 (0–100) */
    val weight: Int,
    /** 그 역량 질문들의 1–5점 평균 (소수 둘째 자리) */
    val score: BigDecimal,
    val questionCount: Int,
)

data class FollowUpView(
    val question: String,
    val answer: String?,
    val skipped: Boolean,
    /** 답변 분석 지표 (건너뛰었으면 null) */
    val metrics: AnswerMetricsView?,
)

data class QuestionFeedbackView(
    /** 본 질문 번호 */
    val seq: Int,
    val competencyName: String,
    val question: String,
    /** 마스킹한 답변. 건너뛰었으면 null */
    val answer: String?,
    val skipped: Boolean,
    val timedOut: Boolean,
    val followUps: List<FollowUpView>,
    /** 1–5. 건너뛴 질문은 1 */
    val score: Int,
    val rationale: String,
    val feedback: String,
    val improvedAnswer: String,
    /** 본 질문 답변의 분석 지표 (REQ-ANA). 건너뛰었으면 null */
    val metrics: AnswerMetricsView?,
)

/** 리포트 상태. PREPARING은 면접이 끝났지만 평가가 아직 만들어지지 않은 상태다(완료 직후, 또는 복구 대기, Issue #53) */
enum class ReportStatus { PREPARING, PENDING, EVALUATED, EVAL_FAILED }

data class ReportView(
    val interviewId: Long,
    val status: ReportStatus,
    /** 사용한 재평가 횟수 */
    val retryCount: Int,
    /** 남은 재평가 횟수 (실패했을 때만 쓸 수 있다) */
    val retriesLeft: Int,
    /** 0–100, 소수 둘째 자리. 평가가 끝나야 있다 */
    val totalScore: BigDecimal?,
    val grade: Grade?,
    val competencyScores: List<CompetencyScoreView>,
    /** 각 최대 3개 */
    val strengths: List<String>,
    val weaknesses: List<String>,
    val questions: List<QuestionFeedbackView>,
    /** 건너뛰지 않은 모든 답변(꼬리 질문 포함)의 지표 요약 (REQ-ANA). 평가가 끝나야 있다 */
    val answerMetrics: AnswerMetricsSummaryView?,
    val evaluatedAt: Instant?,
)

/** 평가가 끝난 면접 한 회차의 점수 (성장 추적 #20) */
data class EvaluatedInterviewScores(
    val interviewId: Long,
    /** 면접이 끝나 평가가 시작된 시각 (회차 순서의 기준) */
    val completedAt: Instant,
    val totalScore: BigDecimal,
    val grade: Grade,
    val competencyScores: List<CompetencyScoreView>,
)

/** 재평가 요청 응답 (202 Accepted) */
data class ReportAccepted(val interviewId: Long, val status: EvaluationStatus, val retryCount: Int)

/** 리포트 조회와 재평가 (REQ-EVAL-04, 05). 채점은 [EvaluationScorer]가 작업 실행기에서 한다 */
@Service
class EvaluationService(
    private val evaluations: EvaluationRepository,
    private val interviews: InterviewEvaluationPort,
    private val scorer: EvaluationScorer,
    private val analysis: AnswerMetricsService,
    private val properties: EvaluationProperties,
    private val clock: Clock,
) {
    /** 리포트. 남의 면접은 404, 아직 평가가 시작되지 않은 면접(진행 중 등)은 409 */
    @Transactional(readOnly = true)
    fun report(user: CurrentUser, interviewId: Long): ReportView {
        val interview = interviews.requireOwned(user, interviewId)
        val evaluation = evaluations.findByInterviewId(interviewId)
            ?: return if (interview.isCompleted) preparing(interviewId) else throw notReady()
        return build(interviewId, evaluation)
    }

    /** 성장 추적(#20)용: 내 평가 완료 면접의 점수, 회차 순서대로. 지운 면접은 평가도 함께 지워져 빠진다 */
    @Transactional(readOnly = true)
    fun evaluatedHistory(userId: Long): List<EvaluatedInterviewScores> =
        evaluations.findByUserIdAndStatusOrderByCreatedAtAscIdAsc(userId, EvaluationStatus.EVALUATED).map {
            EvaluatedInterviewScores(
                interviewId = it.interviewId,
                completedAt = it.createdAt,
                totalScore = checkNotNull(it.totalScore),
                grade = checkNotNull(it.grade),
                competencyScores = it.competencies.map { c -> CompetencyScoreView(c.competencyName, c.weight, c.score, c.questionCount) },
            )
        }

    /**
     * 공유 링크(#18)용: 평가가 끝난 리포트만 돌려준다(아니면 null). 소유권 확인은 부르는 쪽(공유 토큰 확인)이 한다.
     * 이 리포트의 텍스트는 모두 마스킹본이다(답변, LLM 피드백).
     */
    @Transactional(readOnly = true)
    fun evaluatedReport(interviewId: Long): ReportView? =
        evaluations.findByInterviewId(interviewId)
            ?.takeIf { it.status == EvaluationStatus.EVALUATED }
            ?.let { build(interviewId, it) }

    private fun build(interviewId: Long, evaluation: com.mockinterview.evaluation.domain.Evaluation): ReportView {
        val evaluated = evaluation.status == EvaluationStatus.EVALUATED
        val resultOf = evaluation.questions.associateBy { it.seq }
        val transcript = if (evaluated) interviews.transcript(interviewId) else emptyList()
        val answered = transcript.flatMap { it.exchanges }
            .mapNotNull { e -> e.answerId?.takeUnless { e.skipped }?.let { AnswerText(it, e.answer.orEmpty()) } }
        val metricsOf = analysis.metricsFor(answered)
        val questions = transcript.mapNotNull { t ->
            val r = resultOf[t.seq] ?: return@mapNotNull null
            QuestionFeedbackView(
                seq = t.seq,
                competencyName = t.competencyName,
                question = t.main.question,
                answer = t.main.answer?.takeUnless { t.main.skipped },
                skipped = r.skipped,
                timedOut = t.main.timedOut,
                followUps = t.exchanges.drop(1).map {
                    FollowUpView(it.question, it.answer?.takeUnless { _ -> it.skipped }, it.skipped, it.answerId?.let(metricsOf::get))
                },
                score = r.score,
                rationale = r.rationale,
                feedback = r.feedback,
                improvedAnswer = r.improvedAnswer,
                metrics = t.main.answerId?.let(metricsOf::get),
            )
        }
        return ReportView(
            interviewId = interviewId,
            status = ReportStatus.valueOf(evaluation.status.name),
            retryCount = evaluation.retryCount,
            retriesLeft = (properties.maxRetries - evaluation.retryCount).coerceAtLeast(0),
            totalScore = evaluation.totalScore,
            grade = evaluation.grade,
            competencyScores = evaluation.competencies.map { CompetencyScoreView(it.competencyName, it.weight, it.score, it.questionCount) },
            strengths = evaluation.strengths,
            weaknesses = evaluation.weaknesses,
            questions = questions,
            answerMetrics = if (evaluated) analysis.summary(answered) else null,
            evaluatedAt = evaluation.evaluatedAt,
        )
    }

    /** 재평가 (REQ-EVAL-05). 실패한 평가만, 최대 2회, 이용권 차감 없음. 그 외는 409 */
    @Transactional
    fun retry(user: CurrentUser, interviewId: Long): ReportAccepted {
        interviews.requireOwned(user, interviewId)
        val evaluation = evaluations.findByInterviewIdForUpdate(interviewId) ?: throw notReady()
        if (evaluation.status != EvaluationStatus.EVAL_FAILED) {
            throw BusinessException(ErrorCode.INVALID_STATE, "평가에 실패한 면접만 다시 평가할 수 있습니다")
        }
        if (!evaluation.retry(properties.maxRetries, clock.instant())) {
            throw BusinessException(ErrorCode.INVALID_STATE, "재평가는 ${properties.maxRetries}회까지 요청할 수 있습니다")
        }
        scorer.submit(evaluation, LlmCallContext(userId = user.id, forceFake = user.isDemo))
        return ReportAccepted(interviewId, evaluation.status, evaluation.retryCount)
    }

    private fun preparing(interviewId: Long) = ReportView(
        interviewId = interviewId,
        status = ReportStatus.PREPARING,
        retryCount = 0,
        retriesLeft = properties.maxRetries,
        totalScore = null,
        grade = null,
        competencyScores = emptyList(),
        strengths = emptyList(),
        weaknesses = emptyList(),
        questions = emptyList(),
        answerMetrics = null,
        evaluatedAt = null,
    )

    private fun notReady() = BusinessException(ErrorCode.INVALID_STATE, "면접이 끝나야 리포트를 볼 수 있습니다")
}
