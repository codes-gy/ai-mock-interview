package com.mockinterview.evaluation.domain

import jakarta.persistence.CascadeType
import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToMany
import jakarta.persistence.OrderBy
import jakarta.persistence.OrderColumn
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.math.BigDecimal
import java.time.Instant
import java.time.temporal.ChronoUnit

/** 평가 상태 (REQ-EVAL-05). PENDING에서 EVALUATED 또는 EVAL_FAILED로, EVAL_FAILED는 재평가로 다시 PENDING */
enum class EvaluationStatus { PENDING, EVALUATED, EVAL_FAILED }

/** 저장할 역량별 점수 */
data class NewCompetencyScore(val competencyId: Long?, val competencyName: String, val weight: Int, val score: BigDecimal, val questionCount: Int)

/** 저장할 본 질문별 결과 (텍스트는 마스킹본) */
data class NewQuestionResult(
    val seq: Int,
    val questionId: Long?,
    val competencyName: String,
    val skipped: Boolean,
    val score: Int,
    val rationale: String,
    val feedback: String,
    val improvedAnswer: String,
)

data class EvaluationResult(
    /** 채점에 쓴 프롬프트 버전. LLM을 부르지 않았으면(모두 건너뜀) null */
    val promptVersion: String? = null,
    val total: BigDecimal,
    val grade: Grade,
    val competencies: List<NewCompetencyScore>,
    val questions: List<NewQuestionResult>,
    val strengths: List<String>,
    val weaknesses: List<String>,
)

/**
 * 면접 평가 (REQ-EVAL-01~05). 면접 하나에 하나. 채점은 비동기(ADR-012)이며 상태는 [status]가 가진다.
 * 상태를 바꾸는 메서드는 바꿨으면 true, 지금 상태에서 할 일이 아니면 false다(늦게 끝난 작업 무시).
 */
@Entity
@Table(name = "evaluations")
class Evaluation(
    @Column(name = "interview_id", nullable = false)
    val interviewId: Long,

    @Column(name = "user_id", nullable = false)
    val userId: Long,

    now: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: EvaluationStatus = EvaluationStatus.PENDING
        protected set

    @Column(name = "requested_at", nullable = false)
    var requestedAt: Instant = now.dbPrecision()
        protected set

    @Column(name = "evaluated_at")
    var evaluatedAt: Instant? = null
        protected set

    @Column(name = "retry_count", nullable = false)
    var retryCount: Int = 0
        protected set

    @Column(name = "total_score", precision = 5, scale = 2)
    var totalScore: BigDecimal? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "VARCHAR(1)")
    var grade: Grade? = null
        protected set

    /** 채점 프롬프트 버전 (운영 지표 REQ-ADM-02) */
    @Column(name = "prompt_version", length = 40)
    var promptVersion: String? = null
        protected set

    @Version
    @Column(nullable = false)
    val version: Long = 0

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = now.dbPrecision()

    @OneToMany(mappedBy = "evaluation", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("seq ASC")
    protected val competencyList: MutableList<CompetencyScore> = mutableListOf()

    @OneToMany(mappedBy = "evaluation", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("seq ASC")
    protected val questionList: MutableList<QuestionResult> = mutableListOf()

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "evaluation_strengths", joinColumns = [JoinColumn(name = "evaluation_id")])
    @OrderColumn(name = "seq")
    @Column(name = "text", nullable = false, columnDefinition = "TEXT")
    protected val strengthList: MutableList<String> = mutableListOf()

    @ElementCollection(fetch = FetchType.LAZY)
    @CollectionTable(name = "evaluation_weaknesses", joinColumns = [JoinColumn(name = "evaluation_id")])
    @OrderColumn(name = "seq")
    @Column(name = "text", nullable = false, columnDefinition = "TEXT")
    protected val weaknessList: MutableList<String> = mutableListOf()

    val competencies: List<CompetencyScore> get() = competencyList.toList()
    val questions: List<QuestionResult> get() = questionList.toList()
    val strengths: List<String> get() = strengthList.toList()
    val weaknesses: List<String> get() = weaknessList.toList()

    fun isPending(requestedAt: Instant?): Boolean =
        status == EvaluationStatus.PENDING && (requestedAt == null || requestedAt == this.requestedAt)

    /** 채점 결과 저장 (재평가면 이전 결과를 바꾼다) */
    fun complete(result: EvaluationResult, requestedAt: Instant, now: Instant): Boolean {
        if (!isPending(requestedAt)) return false
        competencyList.clear()
        questionList.clear()
        strengthList.clear()
        weaknessList.clear()
        result.competencies.forEachIndexed { i, c ->
            competencyList += CompetencyScore(this, i + 1, c.competencyId, c.competencyName, c.weight, c.score, c.questionCount)
        }
        result.questions.forEach { questionList += QuestionResult(this, it) }
        strengthList += result.strengths
        weaknessList += result.weaknesses
        totalScore = result.total
        grade = result.grade
        promptVersion = result.promptVersion
        status = EvaluationStatus.EVALUATED
        evaluatedAt = now.dbPrecision()
        return true
    }

    fun fail(requestedAt: Instant?, now: Instant): Boolean {
        if (!isPending(requestedAt)) return false
        status = EvaluationStatus.EVAL_FAILED
        evaluatedAt = now.dbPrecision()
        return true
    }

    /** 재평가 요청 (REQ-EVAL-05). 실패한 평가만, [maxRetries]회까지 */
    fun retry(maxRetries: Int, now: Instant): Boolean {
        if (status != EvaluationStatus.EVAL_FAILED || retryCount >= maxRetries) return false
        retryCount += 1
        status = EvaluationStatus.PENDING
        requestedAt = now.dbPrecision()
        evaluatedAt = null
        return true
    }
}

private fun Instant.dbPrecision(): Instant = truncatedTo(ChronoUnit.MICROS)

@Entity
@Table(name = "competency_scores")
class CompetencyScore(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "evaluation_id", nullable = false)
    val evaluation: Evaluation,
    @Column(nullable = false) val seq: Int,
    @Column(name = "competency_id") val competencyId: Long?,
    @Column(name = "competency_name", nullable = false, length = 100) val competencyName: String,
    @Column(nullable = false) val weight: Int,
    @Column(nullable = false, precision = 3, scale = 2) val score: BigDecimal,
    @Column(name = "question_count", nullable = false) val questionCount: Int,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0
}

@Entity
@Table(name = "evaluation_questions")
class QuestionResult(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "evaluation_id", nullable = false)
    val evaluation: Evaluation,
    @Column(nullable = false) val seq: Int,
    @Column(name = "question_id") val questionId: Long?,
    @Column(name = "competency_name", nullable = false, length = 100) val competencyName: String,
    @Column(nullable = false) val skipped: Boolean,
    @Column(nullable = false) val score: Int,
    @Column(nullable = false, columnDefinition = "TEXT") val rationale: String,
    @Column(nullable = false, columnDefinition = "TEXT") val feedback: String,
    @Column(name = "improved_answer", nullable = false, columnDefinition = "TEXT") val improvedAnswer: String,
) {
    constructor(evaluation: Evaluation, r: NewQuestionResult) :
        this(evaluation, r.seq, r.questionId, r.competencyName, r.skipped, r.score, r.rationale, r.feedback, r.improvedAnswer)

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0
}
