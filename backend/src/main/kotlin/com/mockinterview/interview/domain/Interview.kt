package com.mockinterview.interview.domain

import jakarta.persistence.CascadeType
import jakarta.persistence.Column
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
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.time.Instant
import java.time.temporal.ChronoUnit

/** LLM 작업 상태 (ADR-012) */
enum class JobStatus { PENDING, DONE, FAILED }

/** 저장 전 질문 (질문 세트 생성 결과) */
/** 새 본 질문. [source]는 JD(공고), RESUME(이력서 경험), GAP(부족 역량) 중 하나 (REQ-RES-04) */
data class NewQuestion(val competencyId: Long?, val competencyName: String, val text: String, val source: String = "JD")

/**
 * 면접 세션 (기획서 6.3절, 8장).
 *
 * - [status]는 [InterviewStateMachine]으로만 바뀐다 ([apply]).
 * - 질문 세트 생성은 비동기다 ([questionGenerationStatus], ADR-012). 끝나면 첫 질문을 보여 준다.
 * - 진행 위치는 ([positionSeq], [positionFollowUp])이다. 꼬리 질문을 만드는 중([followUpStatus] = PENDING)에는
 *   방금 답한 질문을 가리키고, 그 외에는 지금 답할 질문을 가리킨다.
 *
 * 상태를 바꾸는 메서드는 바꿨으면 true, 지금 상태에서 할 일이 아니면 false를 돌려준다(늦게 끝난 작업 무시).
 * 사용자 요청으로 표에 없는 전이를 하면 [InvalidTransitionException]을 던진다.
 */
@Entity
@Table(name = "interviews")
class Interview protected constructor(
    @Column(name = "user_id", nullable = false)
    val userId: Long,

    @Column(name = "job_posting_id", nullable = false)
    val jobPostingId: Long,

    /** 본 질문 수 (꼬리 질문 제외) */
    @Column(name = "question_count", nullable = false)
    val questionCount: Int,

    now: Instant,

    /** 면접에 쓴 이력서 (선택, REQ-ITV-01, REQ-RES-04). 있으면 경험 기반과 부족 역량 질문을 섞는다 */
    @Column(name = "resume_id")
    val resumeId: Long? = null,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: InterviewStatus = InterviewStatus.READY
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "question_generation_status", nullable = false, length = 20)
    var questionGenerationStatus: JobStatus = JobStatus.PENDING
        protected set

    @Column(name = "question_generation_requested_at", nullable = false)
    var questionGenerationRequestedAt: Instant = now.dbPrecision()
        protected set

    /** 꼬리 질문 생성 중이면 PENDING, 아니면 null */
    @Enumerated(EnumType.STRING)
    @Column(name = "follow_up_status", length = 20)
    var followUpStatus: JobStatus? = null
        protected set

    @Column(name = "follow_up_requested_at")
    var followUpRequestedAt: Instant? = null
        protected set

    @Column(name = "position_seq")
    var positionSeq: Int? = null
        protected set

    @Column(name = "position_follow_up")
    var positionFollowUp: Int? = null
        protected set

    @Column(name = "started_at", nullable = false)
    val startedAt: Instant = now.dbPrecision()

    @Column(name = "last_activity_at", nullable = false)
    var lastActivityAt: Instant = now.dbPrecision()
        protected set

    @Column(name = "ended_at")
    var endedAt: Instant? = null
        protected set

    @Version
    @Column(nullable = false)
    val version: Long = 0

    @OneToMany(mappedBy = "interview", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("seq ASC, followUpIndex ASC")
    protected val questionList: MutableList<Question> = mutableListOf()

    val questions: List<Question> get() = questionList.toList()

    /** 지금 답할 질문. 질문 생성 중, 꼬리 질문 생성 중, 진행 중이 아닐 때는 null */
    val currentQuestion: Question?
        get() = if (status != InterviewStatus.IN_PROGRESS || followUpStatus == JobStatus.PENDING) null else positionQuestion

    /** 진행 위치의 질문 (꼬리 질문 생성 중이면 방금 답한 질문) */
    val positionQuestion: Question?
        get() = questionList.firstOrNull { it.seq == positionSeq && it.followUpIndex == positionFollowUp }

    fun apply(event: InterviewEvent, now: Instant) {
        status = InterviewStateMachine.next(status, event)
        if (status != InterviewStatus.IN_PROGRESS && endedAt == null && event != InterviewEvent.START) endedAt = now.dbPrecision()
    }

    fun touch(now: Instant) {
        lastActivityAt = now.dbPrecision()
    }

    /** 질문 세트를 저장하고 첫 질문을 보여 준다. 진행 중이고 같은 요청의 PENDING일 때만 */
    fun completeQuestionGeneration(planned: List<NewQuestion>, requestedAt: Instant, now: Instant): Boolean {
        if (!isGenerationPending(requestedAt)) return false
        require(planned.isNotEmpty()) { "질문이 없습니다" }
        planned.forEachIndexed { i, q ->
            questionList += Question(this, seq = i + 1, followUpIndex = 0, parent = null, q.competencyId, q.competencyName, q.text, now, q.source)
        }
        questionGenerationStatus = JobStatus.DONE
        askAt(1, 0, now)
        return true
    }

    /** 질문 생성 최종 실패: 면접 `FAILED` (환불은 서비스가 같은 트랜잭션에서 한다) */
    fun failQuestionGeneration(requestedAt: Instant?, now: Instant): Boolean {
        if (!isGenerationPending(requestedAt)) return false
        questionGenerationStatus = JobStatus.FAILED
        apply(InterviewEvent.QUESTION_GENERATION_FAILED, now)
        return true
    }

    private fun isGenerationPending(requestedAt: Instant?) =
        status == InterviewStatus.IN_PROGRESS && questionGenerationStatus == JobStatus.PENDING &&
            (requestedAt == null || requestedAt == questionGenerationRequestedAt)

    /** 답변 뒤 꼬리 질문 생성을 기다린다 */
    fun requestFollowUp(now: Instant) {
        check(currentQuestion != null) { "답할 질문이 없습니다" }
        followUpStatus = JobStatus.PENDING
        followUpRequestedAt = now.dbPrecision()
        touch(now)
    }

    fun isFollowUpPending(requestedAt: Instant?): Boolean =
        status == InterviewStatus.IN_PROGRESS && followUpStatus == JobStatus.PENDING &&
            (requestedAt == null || requestedAt == followUpRequestedAt)

    /** 꼬리 질문을 붙이고 보여 준다 */
    fun completeFollowUp(text: String, requestedAt: Instant, now: Instant): Boolean {
        if (!isFollowUpPending(requestedAt)) return false
        val answered = checkNotNull(positionQuestion)
        val main = answered.parent ?: answered
        val next = answered.followUpIndex + 1
        questionList += Question(this, answered.seq, next, main, main.competencyId, main.competencyName, text, now, main.source)
        clearFollowUp()
        askAt(answered.seq, next, now)
        return true
    }

    /**
     * 꼬리 질문 생성 실패: 면접을 실패시키지 않고 꼬리 질문 없이 다음 질문으로 넘어간다(마지막이면 `COMPLETED`).
     * @return 이번 호출로 [InterviewStatus.COMPLETED]가 되었으면 [NextStep.COMPLETE], 다음 질문이면 [NextStep.NEXT_QUESTION], 할 일이 없었으면 null
     */
    fun skipFollowUp(requestedAt: Instant?, now: Instant): NextStep? {
        if (!isFollowUpPending(requestedAt)) return null
        clearFollowUp()
        return moveToNextMainQuestion(now)
    }

    /** 다음 본 질문을 보여 주거나, 마지막이었으면 `COMPLETED`로 바꾼다 */
    fun moveToNextMainQuestion(now: Instant): NextStep {
        val seq = checkNotNull(positionSeq)
        return if (seq >= questionCount) {
            apply(InterviewEvent.ANSWER_LAST_QUESTION, now)
            touch(now)
            NextStep.COMPLETE
        } else {
            askAt(seq + 1, 0, now)
            NextStep.NEXT_QUESTION
        }
    }

    fun isLastMainQuestion(question: Question): Boolean = question.seq >= questionCount

    private fun clearFollowUp() {
        followUpStatus = null
        followUpRequestedAt = null
    }

    private fun askAt(seq: Int, followUp: Int, now: Instant) {
        positionSeq = seq
        positionFollowUp = followUp
        checkNotNull(positionQuestion) { "질문이 없습니다: $seq-$followUp" }.markAsked(now)
        touch(now)
    }

    companion object {
        /** 면접 시작: `READY`에서 `IN_PROGRESS`로 (기획서 8장). 질문 생성은 PENDING으로 시작한다. */
        fun start(userId: Long, jobPostingId: Long, questionCount: Int, now: Instant, resumeId: Long? = null): Interview =
            Interview(userId, jobPostingId, questionCount, now, resumeId).apply { apply(InterviewEvent.START, now) }
    }
}

/** PostgreSQL TIMESTAMPTZ는 마이크로초까지 저장한다. 저장 전후 값이 같아야 요청 시각으로 작업을 구별할 수 있다. */
fun Instant.dbPrecision(): Instant = truncatedTo(ChronoUnit.MICROS)

/** 질문. 본 질문은 followUpIndex 0, 꼬리 질문은 1부터이고 [parent]가 본 질문이다. */
@Entity
@Table(name = "questions")
class Question(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "interview_id", nullable = false)
    val interview: Interview,

    /** 본 질문 순서 (1부터). 꼬리 질문은 본 질문과 같은 값 */
    @Column(nullable = false)
    val seq: Int,

    @Column(name = "follow_up_index", nullable = false)
    val followUpIndex: Int,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "parent_id")
    val parent: Question?,

    @Column(name = "competency_id")
    val competencyId: Long?,

    /** 질문을 만들 때의 역량 이름 (공고가 바뀌어도 면접 기록은 그대로 보이게) */
    @Column(name = "competency_name", nullable = false, length = 100)
    val competencyName: String,

    @Column(nullable = false, columnDefinition = "TEXT")
    val text: String,

    now: Instant,

    /** 질문 출처: JD, RESUME, GAP (꼬리 질문은 본 질문을 따른다) */
    @Column(nullable = false, length = 20)
    val source: String = "JD",
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = now.dbPrecision()

    /** 사용자에게 보여 준 시각. 제한 시간은 여기서부터 센다 (REQ-ITV-04) */
    @Column(name = "asked_at")
    var askedAt: Instant? = null
        protected set

    fun markAsked(now: Instant) {
        if (askedAt == null) askedAt = now.dbPrecision()
    }
}

/** 답변. 질문당 하나 (질문별 유일 제약), 저장은 `InterviewStore.insertAnswer`로만 한다 (중복 제출 방지, REQ-ITV-05). */
@Entity
@Table(name = "answers")
class Answer protected constructor() {
    @Id
    val id: Long = 0

    @Column(name = "interview_id", nullable = false)
    val interviewId: Long = 0

    @Column(name = "question_id", nullable = false)
    val questionId: Long = 0

    /** 마스킹한 답변 (REQ-PII-07). 원문은 저장하지 않는다 */
    @Column(name = "text_masked", nullable = false, columnDefinition = "TEXT")
    val textMasked: String = ""

    @Column(nullable = false)
    val skipped: Boolean = false

    @Column(name = "timed_out", nullable = false)
    val timedOut: Boolean = false

    @Column(name = "submitted_at", nullable = false)
    val submittedAt: Instant = Instant.EPOCH

    @Column(name = "idempotency_key", nullable = false, length = 100)
    val idempotencyKey: String = ""
}
