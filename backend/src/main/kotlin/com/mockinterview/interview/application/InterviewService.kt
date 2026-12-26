package com.mockinterview.interview.application

import com.mockinterview.analysis.application.AnswerMetricsService
import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.ownedBy
import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.common.events.ChunkedTextSender
import com.mockinterview.common.events.NamedEvent
import com.mockinterview.common.events.StreamSnapshotSource
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.domain.LedgerType
import com.mockinterview.interview.domain.Answer
import com.mockinterview.interview.domain.Interview
import com.mockinterview.interview.domain.InterviewRules
import com.mockinterview.interview.domain.InterviewStatus
import com.mockinterview.interview.domain.JobStatus
import com.mockinterview.interview.domain.NextStep
import com.mockinterview.interview.infra.AnswerRepository
import com.mockinterview.interview.infra.InterviewRepository
import com.mockinterview.interview.infra.InterviewStore
import com.mockinterview.jobposting.application.InterviewJobPostingView
import com.mockinterview.jobposting.application.JobPostingService
import com.mockinterview.jobposting.application.JobPostingUsage
import com.mockinterview.jobposting.application.QuestionSetService
import com.mockinterview.llm.application.AiUsageLimiter
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.privacy.application.PiiMaskingService
import com.mockinterview.resume.application.ResumeService
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Clock
import java.time.Instant

data class StartInterviewCommand(val jobPostingId: Long, val questionCount: Int?, val resumeId: Long? = null)

data class SubmitAnswerCommand(val questionId: Long, val text: String)

/** 면접 시작 응답 (202 Accepted). 질문은 비동기로 만들어진다 */
data class InterviewAccepted(val id: Long, val status: InterviewStatus, val questionGenerationStatus: JobStatus)

/** 화면이 지금 무엇을 보여 줘야 하는지 */
enum class InterviewStep {
    /** 질문 세트를 만드는 중 */
    GENERATING_QUESTIONS,

    /** 지금 질문에 답할 차례 */
    ANSWERING,

    /** 방금 답한 질문의 꼬리 질문을 만드는 중 */
    GENERATING_FOLLOW_UP,

    /** 진행 중이 아니다 (완료, 포기, 만료, 실패 등) */
    ENDED,
}

data class CurrentQuestionView(
    val id: Long,
    /** 본 질문 번호 (1부터) */
    val seq: Int,
    /** 0이면 본 질문, 1 이상이면 꼬리 질문 차수 */
    val followUpIndex: Int,
    val competencyName: String,
    val text: String,
    /** 질문 출처: JD(공고 역량), RESUME(이력서 경험), GAP(부족 역량). 꼬리 질문은 본 질문을 따른다 */
    val source: String,
    /** 질문을 보여 준 서버 시각. 제한 시간은 여기서부터 센다 */
    val askedAt: Instant,
    /** 이 시각까지 제출하면 정상, 넘으면 시간 초과로 기록된다 (거부하지 않음) */
    val deadline: Instant,
    val timeLimitSeconds: Long,
    /** 서버 시각 기준 남은 시간 (0 이상) */
    val remainingMillis: Long,
)

/** 면접 상태와 현재 질문 (이어하기, REQ-ITV-06) */
data class InterviewView(
    val id: Long,
    val status: InterviewStatus,
    val step: InterviewStep,
    val questionGenerationStatus: JobStatus,
    /** 본 질문 수 */
    val questionCount: Int,
    /** 제출한 답변 수 (꼬리 질문, 건너뛰기 포함) */
    val answerCount: Int,
    val currentQuestion: CurrentQuestionView?,
    /** 면접에 쓴 공고. 목록에서 삭제한 공고도 보인다 */
    val jobPosting: InterviewJobPostingView?,
    /** 이 면접으로 차감한 이용권을 돌려받았으면 true */
    val refunded: Boolean,
    val startedAt: Instant,
    val lastActivityAt: Instant,
    /** 진행 중이면 이 시각을 넘겨 활동이 없을 때 만료된다 */
    val expiresAt: Instant?,
    val endedAt: Instant?,
    val serverTime: Instant,
)

data class AnswerAccepted(
    val answerId: Long,
    val questionId: Long,
    val skipped: Boolean,
    val timedOut: Boolean,
    val submittedAt: Instant,
    val interview: InterviewView,
)

data class InterviewSummary(
    val id: Long,
    val status: InterviewStatus,
    val jobPostingId: Long,
    val questionCount: Int,
    val startedAt: Instant,
    val endedAt: Instant?,
)

/**
 * 면접 세션 유스케이스 (REQ-ITV-01~08, REQ-LLM-06). 질문 세트와 꼬리 질문은 작업 실행기에서 만든다 (ADR-012).
 */
@Service
class InterviewService(
    private val interviews: InterviewRepository,
    private val answers: AnswerRepository,
    private val store: InterviewStore,
    private val jobPostings: JobPostingService,
    private val questionSets: QuestionSetService,
    private val resumes: ResumeService,
    private val credits: CreditService,
    private val aiUsage: AiUsageLimiter,
    private val masking: PiiMaskingService,
    private val answerMetrics: AnswerMetricsService,
    private val lifecycle: InterviewLifecycle,
    private val questionGenerator: InterviewQuestionGenerator,
    private val followUpGenerator: FollowUpQuestionGenerator,
    private val streamSender: ChunkedTextSender,
    private val streamCloser: InterviewStreamCloser,
    private val snapshotSources: List<StreamSnapshotSource>,
    private val jobs: BackgroundJobs,
    private val rules: InterviewRules,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    /**
     * 면접 시작 (REQ-ITV-01, REQ-CRD-03, REQ-LLM-06). 한 트랜잭션에서
     * 입력 확인(400, 404, 409) 후 진행 중 면접(409), 하루 상한과 서비스 전체 비용 상한(429), 저장과 이용권 차감(402)을 하고 202로 응답한다.
     * 차감에는 면접 ID가 필요해서 저장 후 차감하며, 차감이 실패하면 저장도 롤백된다.
     * 질문 세트는 커밋 뒤 작업 실행기에서 만든다.
     */
    @Transactional
    fun start(user: CurrentUser, command: StartInterviewCommand): InterviewAccepted {
        val count = command.questionCount ?: questionSets.defaultQuestionCount
        questionSets.countViolation(count)?.let { throw BusinessException(ErrorCode.VALIDATION_FAILED, it) }
        jobPostings.requireUsableForInterview(user, command.jobPostingId)
        command.resumeId?.let { resumes.requireUsableForInterview(user, it) }

        if (interviews.existsByUserIdAndStatus(user.id, InterviewStatus.IN_PROGRESS)) throw inProgress()
        val now = clock.instant()
        val window = rules.dayWindow(now)
        // 지운 면접의 시작 기록도 센다: 기록을 지워 상한을 우회하지 못하게 (Issue #67)
        val startedToday = interviews.countStartedBetween(user.id, window.start, window.endExclusive) +
            interviews.countDeletedStartsBetween(user.id, window.start, window.endExclusive)
        if (rules.dailyLimitReached(startedToday.toInt())) {
            throw BusinessException(ErrorCode.RATE_LIMITED, "면접은 하루 ${rules.dailyStartLimit}회까지 시작할 수 있습니다")
        }
        aiUsage.requireBudget(user) // 서비스 전체 하루 비용 상한 (REQ-LLM-08)

        val draft = Interview.start(user.id, command.jobPostingId, count, now, command.resumeId)
        // 동시에 시작하면 부분 유일 인덱스가 한 건만 남긴다 (뒤의 요청은 앞의 커밋을 기다린 뒤 null)
        val id = store.insertIfNoneInProgress(draft) ?: throw inProgress()
        credits.deductForInterview(user.id, id)

        val requestedAt = draft.questionGenerationRequestedAt
        jobs.submitAfterCommit("interview-questions:$id") { questionGenerator.generate(id, requestedAt, user) }
        return InterviewAccepted(id, draft.status, draft.questionGenerationStatus)
    }

    /** 질문 실시간 표시 스트림 (REQ-RT-01, 02). 내 면접만(404). 지금 질문이 있으면 완성본을 먼저 보낸다 */
    fun openStream(user: CurrentUser, id: Long): SseEmitter {
        val snapshots = transactions.execute {
            val interview = interviews.findById(id).orElse(null).ownedBy(user) { it.userId }
            val question = interview.currentQuestion?.let { NamedEvent(QuestionStreamer.SNAPSHOT_EVENT, QuestionSnapshot(it.id, it.text)) }
            listOfNotNull(question) + snapshotSources.flatMap { it.snapshots(id) }
        }!!
        return streamSender.subscribe(id, snapshots)
    }

    /** 이어하기 (REQ-ITV-06): 상태, 현재 질문, 남은 시간. 24시간이 지났으면 먼저 `EXPIRED`로 바꾼다 */
    fun get(user: CurrentUser, id: Long): InterviewView {
        expireIfDue(user, id)
        return transactions.execute { view(interviews.findById(id).orElse(null).ownedBy(user) { it.userId }) }!!
    }

    @Transactional(readOnly = true)
    fun list(user: CurrentUser): List<InterviewSummary> =
        interviews.findByUserIdOrderByStartedAtDescIdDesc(user.id).map {
            InterviewSummary(it.id, it.status, it.jobPostingId, it.questionCount, it.startedAt, it.endedAt)
        }

    /**
     * 답변 제출 (REQ-ITV-02~05, 07, 08). 저장 후 다음 단계로 간다: 꼬리 질문(비동기 생성), 다음 질문, 또는 `COMPLETED`.
     *
     * - 같은 멱등 키로 다시 오면 처음 결과를 그대로 돌려준다(면접이 그 사이 끝났어도)
     * - 다른 키로 이미 답한 질문에 또 오면 409 `DUPLICATE`
     * - 진행 중이 아니면 409 `INVALID_STATE`. 만료 시각이 지났으면 먼저 `EXPIRED`로 바꾼다
     * - 제한 시간이 지난 제출도 받되 `timedOut`으로 기록한다(서버 시각 기준)
     */
    fun submitAnswer(user: CurrentUser, id: Long, idempotencyKey: String?, command: SubmitAnswerCommand): AnswerAccepted {
        val key = idempotencyKey?.trim().orEmpty()
        if (key.isEmpty() || key.length > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw BusinessException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key 헤더가 필요합니다 (1–${MAX_IDEMPOTENCY_KEY_LENGTH}자)")
        }
        rules.answerViolation(command.text)?.let { throw BusinessException(ErrorCode.VALIDATION_FAILED, it) }
        expireIfDue(user, id)

        return transactions.execute {
            val interview = interviews.findByIdForUpdate(id).ownedBy(user) { it.userId }
            answers.findByInterviewIdAndIdempotencyKey(id, key)?.let { previous ->
                if (previous.questionId != command.questionId) {
                    throw BusinessException(ErrorCode.DUPLICATE, "이 멱등 키는 다른 질문의 답변에 이미 쓰였습니다")
                }
                return@execute accepted(previous, interview)
            }
            if (interview.status != InterviewStatus.IN_PROGRESS) {
                throw BusinessException(ErrorCode.INVALID_STATE, "${interview.status} 상태의 면접에는 답변할 수 없습니다")
            }
            val question = interview.currentQuestion
            if (question == null || question.id != command.questionId) {
                if (answers.findByQuestionId(command.questionId)?.interviewId == id) throw alreadyAnswered()
                throw BusinessException(ErrorCode.INVALID_STATE, "지금 답할 질문이 아닙니다")
            }

            val now = clock.instant()
            val skipped = rules.isSkip(command.text)
            val timedOut = rules.isTimedOut(checkNotNull(question.askedAt), now)
            val text = if (skipped) "" else masking.mask(command.text.trim())
            val answerId = store.insertAnswer(id, question.id, text, skipped, timedOut, now, key) ?: throw alreadyAnswered()
            if (!skipped) answerMetrics.record(answerId, text) // 답변 분석 지표 (REQ-ANA, 마스킹본으로 계산)

            when (val step = rules.nextStep(question.followUpIndex, skipped, interview.isLastMainQuestion(question))) {
                NextStep.FOLLOW_UP -> {
                    interview.requestFollowUp(now)
                    val requestedAt = checkNotNull(interview.followUpRequestedAt)
                    val context = LlmCallContext(userId = user.id, forceFake = user.isDemo)
                    jobs.submitAfterCommit("interview-follow-up:$id") { followUpGenerator.generate(id, requestedAt, context) }
                    lifecycle.publish(interview)
                }
                else -> {
                    val result = interview.moveToNextMainQuestion(now)
                    check(result == step) { "다음 단계 판단이 어긋남: $step != $result" }
                    lifecycle.advanced(interview, step, now)
                }
            }
            interviews.flush()
            accepted(answers.findByQuestionId(question.id)!!, interview)
        }!!
    }

    /** 포기 (REQ-ITV-07): `ABANDONED`, 답변 0개면 환불 (REQ-CRD-04). 진행 중이 아니면 409 */
    /**
     * 면접 기록 삭제 (REQ-RET-03). 진행 중인 면접은 409(먼저 포기한다). 질문, 답변, 평가, 리포트도 함께 지워진다.
     * 이 면접에만 쓰여 목록에서 숨겨 둔 공고(soft delete)는 함께 완전히 지운다.
     */
    @Transactional
    fun delete(user: CurrentUser, id: Long) {
        val interview = interviews.findByIdForUpdate(id).ownedBy(user) { it.userId }
        if (interview.status == InterviewStatus.IN_PROGRESS) {
            throw BusinessException(ErrorCode.INVALID_STATE, "진행 중인 면접은 지울 수 없습니다. 먼저 면접을 포기해 주세요")
        }
        val postingId = interview.jobPostingId
        interviews.keepStartRecord(id)
        interviews.deleteHard(id)
        streamCloser.closeAfterCommit(listOf(id)) // 열린 면접 스트림도 끊는다 (Issue #72)
        jobPostings.purgeIfHiddenAndUnused(postingId)
    }

    /** 내 면접 기록을 모두 지운다 (REQ-RET-03, 데이터 삭제). 진행 중인 면접이 있으면 409 */
    @Transactional
    fun deleteAllFor(user: CurrentUser) {
        if (interviews.existsByUserIdAndStatus(user.id, InterviewStatus.IN_PROGRESS)) {
            throw BusinessException(ErrorCode.INVALID_STATE, "진행 중인 면접이 있습니다. 면접을 끝내거나 포기한 뒤 지워 주세요")
        }
        interviews.keepStartRecordsOfUser(user.id)
        streamCloser.closeAllOfUserAfterCommit(user.id) // 지우기 전에 ID를 읽어 둔다 (Issue #72)
        interviews.deleteAllByUser(user.id)
    }

    fun abandon(user: CurrentUser, id: Long): InterviewView {
        expireIfDue(user, id)
        return transactions.execute {
            val interview = interviews.findByIdForUpdate(id).ownedBy(user) { it.userId }
            lifecycle.abandon(interview, clock.instant())
            interviews.flush()
            view(interview)
        }!!
    }

    /** 만료 판단은 별도 트랜잭션에서 먼저 한다. 뒤의 요청이 409로 롤백되어도 만료와 환불은 남아야 한다 */
    private fun expireIfDue(user: CurrentUser, id: Long) {
        transactions.executeWithoutResult {
            val interview = interviews.findByIdForUpdate(id).ownedBy(user) { it.userId }
            lifecycle.expireIfDue(interview, clock.instant())
        }
    }

    private fun accepted(answer: Answer, interview: Interview) =
        AnswerAccepted(answer.id, answer.questionId, answer.skipped, answer.timedOut, answer.submittedAt, view(interview))

    private fun view(interview: Interview): InterviewView {
        val now = clock.instant()
        val current = interview.currentQuestion?.let { q ->
            val askedAt = checkNotNull(q.askedAt)
            CurrentQuestionView(
                id = q.id,
                seq = q.seq,
                followUpIndex = q.followUpIndex,
                competencyName = q.competencyName,
                text = q.text,
                source = q.source,
                askedAt = askedAt,
                deadline = rules.deadline(askedAt),
                timeLimitSeconds = rules.answerTimeLimit.seconds,
                remainingMillis = rules.remaining(askedAt, now).toMillis(),
            )
        }
        val inProgress = interview.status == InterviewStatus.IN_PROGRESS
        val step = when {
            !inProgress -> InterviewStep.ENDED
            interview.questionGenerationStatus == JobStatus.PENDING -> InterviewStep.GENERATING_QUESTIONS
            interview.followUpStatus == JobStatus.PENDING -> InterviewStep.GENERATING_FOLLOW_UP
            else -> InterviewStep.ANSWERING
        }
        return InterviewView(
            id = interview.id,
            status = interview.status,
            step = step,
            questionGenerationStatus = interview.questionGenerationStatus,
            questionCount = interview.questionCount,
            answerCount = answers.countByInterviewId(interview.id).toInt(),
            currentQuestion = current,
            jobPosting = jobPostings.findForInterview(interview.userId, interview.jobPostingId),
            refunded = credits.ledger(interview.userId).any { it.interviewId == interview.id && it.type == LedgerType.REFUND },
            startedAt = interview.startedAt,
            lastActivityAt = interview.lastActivityAt,
            expiresAt = if (inProgress) rules.expiresAt(interview.lastActivityAt) else null,
            endedAt = interview.endedAt,
            serverTime = now,
        )
    }

    private fun inProgress() = BusinessException(ErrorCode.INVALID_STATE, "이미 진행 중인 면접이 있습니다")

    private fun alreadyAnswered() = BusinessException(ErrorCode.DUPLICATE, "이미 답변을 제출한 질문입니다")

    private companion object {
        const val MAX_IDEMPOTENCY_KEY_LENGTH = 100
    }
}

/** 공고 모듈의 포트 구현: 면접에 쓴 공고는 삭제해도 목록에서만 숨긴다 */
@Component
class InterviewJobPostingUsage(private val interviews: InterviewRepository) : JobPostingUsage {
    override fun isUsed(jobPostingId: Long): Boolean = interviews.existsByJobPostingId(jobPostingId)
}
