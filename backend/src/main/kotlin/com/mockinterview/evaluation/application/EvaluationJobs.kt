package com.mockinterview.evaluation.application

import org.springframework.context.ApplicationEventPublisher
import com.mockinterview.common.events.UserNotice
import com.mockinterview.common.events.NoticeKind
import com.mockinterview.auth.application.AuthService
import com.mockinterview.auth.application.toCurrentUser
import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.async.StaleJobHandler
import com.mockinterview.common.events.UserEvent
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.evaluation.domain.EvaluationStatus
import com.mockinterview.evaluation.domain.CompetencyWeight
import com.mockinterview.evaluation.domain.Evaluation
import com.mockinterview.evaluation.domain.EvaluationResult
import com.mockinterview.evaluation.domain.InvalidScoreException
import com.mockinterview.evaluation.domain.NewCompetencyScore
import com.mockinterview.evaluation.domain.NewQuestionResult
import com.mockinterview.evaluation.domain.QuestionScoreInput
import com.mockinterview.evaluation.domain.ScoreCalculator
import com.mockinterview.evaluation.infra.EvaluationRepository
import com.mockinterview.evaluation.infra.EvaluationStore
import com.mockinterview.interview.application.InterviewCompleted
import com.mockinterview.interview.application.InterviewEvaluationPort
import com.mockinterview.interview.application.MainQuestionTranscript
import com.mockinterview.jobposting.application.JobPostingService
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.task.AnswerScoringInput
import com.mockinterview.llm.application.task.AnswerScoringOutput
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.ScoringQuestion
import com.mockinterview.privacy.application.PiiMaskingService
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit

/** SSE 이벤트의 resourceType. resourceId는 면접 ID다 (프론트 `features/reports`가 같은 값을 쓴다) */
const val REPORT_RESOURCE = "INTERVIEW_REPORT"

/** 평가 정책 값 (기획서 7장 "평가 재시도 최대 2회"). application.yml의 `app.evaluation` */
@ConfigurationProperties("app.evaluation")
data class EvaluationProperties(
    /** 사용자가 요청할 수 있는 재평가 횟수 */
    val maxRetries: Int = 2,
)

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(EvaluationProperties::class)
class EvaluationConfig

internal fun Instant.dbPrecision(): Instant = truncatedTo(ChronoUnit.MICROS)

/**
 * 평가 시작 (REQ-ITV-07 "평가 시작"). 면접이 COMPLETED로 커밋된 뒤 평가를 PENDING으로 만들고 채점 작업을 제출한다.
 *
 * AFTER_COMMIT 시점의 스레드에는 끝난 트랜잭션이 묶여 있으므로 새 트랜잭션(REQUIRES_NEW)에서 저장한다 (개발 기록 사례 7).
 * 작업 스레드에는 로그인 정보가 없으므로 데모 여부는 사용자 정보에서 읽어 LLM 호출 정보에 담는다 (REQ-AUTH-05).
 */
@Component
class EvaluationStarter(
    private val store: EvaluationStore,
    private val evaluations: EvaluationRepository,
    private val scorer: EvaluationScorer,
    private val auth: AuthService,
    transactionManager: PlatformTransactionManager,
    private val clock: Clock,
) {
    private val newTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(event: InterviewCompleted) {
        startIfAbsent(event.interviewId, event.userId)
    }

    /**
     * 평가가 없으면 PENDING으로 만들고 채점을 제출한다. 만들었으면 true. 새 트랜잭션에서 하며 멱등이다
     * (면접당 평가 유일 제약과 ON CONFLICT DO NOTHING이라 동시에 불러도 하나만 만들고 제출도 한 번이다).
     * 완료 이벤트와 복구([MissingEvaluationHandler])가 함께 쓴다.
     */
    fun startIfAbsent(interviewId: Long, userId: Long): Boolean =
        newTransaction.execute {
            if (!store.insertPendingIfAbsent(interviewId, userId, clock.instant().dbPrecision())) return@execute false
            val evaluation = checkNotNull(evaluations.findByInterviewId(interviewId))
            scorer.submit(evaluation, LlmCallContext(userId, forceFake = auth.me(userId).toCurrentUser().isDemo))
            true
        } ?: false
}

/**
 * 평가 없이 남은 COMPLETED 면접 복구 (Issue #53, ADR-012 5단계). 완료 이벤트 처리(평가 생성)가 실패하거나 그 사이 서버가
 * 재시작되면 평가가 없는 면접이 남는다. 오래 멈춘 작업 복구와 같은 주기(시작 시와 1분마다)로 돈다.
 *
 * - 대상: 끝난 지 `app.async.stale-after`(5분)가 지났는데 평가가 없는 COMPLETED 면접. 정확히 5분은 정상 처리 중으로 보고 둔다
 * - 평가를 PENDING으로 만들고 채점을 제출한다. 두 번, 동시에 돌아도 평가는 하나다([EvaluationStarter.startIfAbsent])
 *
 * @return 이번에 만든 평가 수
 */
@Component
class MissingEvaluationHandler(
    private val interviews: InterviewEvaluationPort,
    private val starter: EvaluationStarter,
) : StaleJobHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    override val name = "evaluation-missing"

    override fun failStaleJobs(staleBefore: Instant): Int =
        interviews.completedEndedBefore(staleBefore).count { interview ->
            starter.startIfAbsent(interview.id, interview.userId).also {
                if (it) log.warn("평가 없이 남은 면접의 평가를 만듦 interviewId={}", interview.id)
            }
        }
}

/**
 * 채점 작업 (REQ-EVAL-01, 02, 04, 05 / ADR-012). 작업 실행기 스레드에서 돈다.
 *
 * - 꼬리 질문은 본 질문과 묶어 한 번 채점한다(본 질문 하나당 점수 하나). 꼬리 질문은 본 질문의 역량을 더 확인하려는 것이라
 *   따로 점수를 매기면 같은 역량이 꼬리 질문 수만큼 더 무겁게 반영된다
 * - 본 질문을 건너뛴 질문은 LLM에 보내지 않고 1점으로 계산한다 (REQ-EVAL-02). 전부 건너뛰면 LLM을 부르지 않는다
 * - 점수 1–5 정수 검증은 게이트웨이(출력 스키마, 출력 검사)가 먼저 하고 재요청한다. 여기서도 한 번 더 확인한다
 * - 총점, 등급은 [ScoreCalculator]가 계산한다. LLM이 준 문장(근거, 피드백, 개선 답안, 강점, 약점)은 마스킹해서 저장한다 (REQ-PII-07)
 * - 최종 실패하면 EVAL_FAILED. 이용권은 건드리지 않는다
 */
@Component
class EvaluationScorer(
    private val notices: ApplicationEventPublisher,
    private val evaluations: EvaluationRepository,
    private val interviews: InterviewEvaluationPort,
    private val jobPostings: JobPostingService,
    private val gateway: LlmGateway,
    private val masking: PiiMaskingService,
    private val events: UserEventHub,
    private val jobs: BackgroundJobs,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
    private val feedbackStreamer: FeedbackStreamer,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 커밋 뒤 작업 실행기에 제출한다 (트랜잭션 안에서 부른다) */
    fun submit(evaluation: Evaluation, context: LlmCallContext) {
        val interviewId = evaluation.interviewId
        val requestedAt = evaluation.requestedAt
        events.publish(evaluation.userId, UserEvent.statusChanged(REPORT_RESOURCE, interviewId, evaluation.status.name))
        jobs.submitAfterCommit("evaluation:$interviewId") { score(interviewId, requestedAt, context) }
    }

    fun score(interviewId: Long, requestedAt: Instant, context: LlmCallContext) {
        val pending = transactions.execute {
            evaluations.findByInterviewId(interviewId)?.takeIf { it.isPending(requestedAt) } != null
        } ?: false
        if (!pending) return // 복구로 이미 끝남

        val result = try {
            evaluate(interviewId, context)
        } catch (e: LlmUnavailableException) {
            log.warn("채점 최종 실패 interviewId={} reason={}", interviewId, e.reason)
            null
        } catch (e: InvalidScoreException) {
            log.warn("채점 결과에 범위 밖 점수 interviewId={} score={}", interviewId, e.score)
            null
        } catch (e: Exception) {
            log.error("채점 중 예상하지 못한 오류 interviewId={}", interviewId, e)
            null
        }

        transactions.executeWithoutResult {
            val evaluation = evaluations.findByInterviewIdForUpdate(interviewId) ?: return@executeWithoutResult
            val now = clock.instant()
            val changed = if (result != null) {
                evaluation.complete(result, requestedAt, now).also { if (it) interviews.markEvaluated(interviewId, now) }
            } else {
                evaluation.fail(requestedAt, now).also { if (it) interviews.markEvaluationFailed(interviewId, now) }
            }
            if (changed) {
                events.publish(evaluation.userId, UserEvent.statusChanged(REPORT_RESOURCE, interviewId, evaluation.status.name))
                val kind = if (evaluation.status == EvaluationStatus.EVALUATED) NoticeKind.REPORT_READY else NoticeKind.REPORT_FAILED
                notices.publishEvent(UserNotice(evaluation.userId, kind, interviewId)) // 알림 (REQ-NTF-01)
            }
            // 저장한 피드백만 커밋 뒤에 조각으로 보낸다 (REQ-RT-01, 03)
            if (changed && result != null) feedbackStreamer.announce(interviewId, result.questions.map { it.seq to it.feedback })
        }
    }

    private fun evaluate(interviewId: Long, context: LlmCallContext): EvaluationResult {
        val interview = checkNotNull(interviews.find(interviewId)) { "면접이 없습니다: $interviewId" }
        val transcript = interviews.transcript(interviewId)
        check(transcript.isNotEmpty()) { "채점할 질문이 없습니다: $interviewId" }
        val competencies = jobPostings.findCompetenciesForInterview(interview.userId, interview.jobPostingId)

        val answered = transcript.filterNot { it.skipped }
        val output: AnswerScoringOutput? = if (answered.isEmpty()) null else gateway.execute(
            AnswerScoringTask,
            AnswerScoringInput(
                competencies = competencies.map { CompetencyRef(it.name, it.description) }.ifEmpty {
                    transcript.map { it.competencyName }.distinct().map { CompetencyRef(it, it) }
                },
                questions = answered.map { ScoringQuestion(it.competencyName, it.main.question, answerText(it)) },
            ),
            context,
        )
        val scoreOf = answered.mapIndexed { i, t -> t.seq to output!!.scores.single { it.questionNumber == i + 1 } }.toMap()

        val questions = transcript.map { t ->
            val s = scoreOf[t.seq]
            if (s == null) {
                NewQuestionResult(t.seq, t.questionId, t.competencyName, true, ScoreCalculator.SKIPPED_SCORE, SKIPPED_RATIONALE, SKIPPED_FEEDBACK, "")
            } else {
                val texts = masking.maskAll(listOf(s.rationale, s.feedback, s.improvedAnswer))
                NewQuestionResult(t.seq, t.questionId, t.competencyName, false, ScoreCalculator.requireValidScore(s.score), texts[0], texts[1], texts[2])
            }
        }

        val calculated = ScoreCalculator.calculate(
            questions.map { QuestionScoreInput(it.competencyName, if (it.skipped) null else it.score) },
            competencies.map { CompetencyWeight(it.name, it.weight) },
        )
        val idOf = transcript.associate { it.competencyName to it.competencyId }
        return EvaluationResult(
            promptVersion = if (output == null) null else AnswerScoringTask.promptVersion,
            total = calculated.total,
            grade = calculated.grade,
            competencies = calculated.competencies.map { NewCompetencyScore(idOf[it.key], it.key, it.weight, it.average, it.questionCount) },
            questions = questions,
            strengths = masking.maskAll(output?.strengths.orEmpty()),
            weaknesses = masking.maskAll(output?.weaknesses.orEmpty()),
        )
    }

    /** 본 질문의 답변과 꼬리 질문 문답을 한 덩어리로 묶는다 */
    private fun answerText(t: MainQuestionTranscript): String = buildString {
        append(t.main.answer.orEmpty())
        t.exchanges.drop(1).forEach { e ->
            append("\n\n[꼬리 질문 ${e.followUpIndex}] ").append(e.question)
            append("\n[답변] ").append(if (e.answer == null || e.skipped) "(건너뜀)" else e.answer)
        }
    }

    private companion object {
        const val SKIPPED_RATIONALE = "답변을 건너뛰어 1점으로 계산했습니다."
        const val SKIPPED_FEEDBACK = "짧게라도 답하면 경험을 평가받을 수 있습니다."
    }
}

/** 5분 넘게 PENDING인 채점은 EVAL_FAILED로 바꾼다 (ADR-012 5단계). 재평가로 다시 시도할 수 있다 */
@Component
class EvaluationStaleJobHandler(
    private val notices: ApplicationEventPublisher,
    private val evaluations: EvaluationRepository,
    private val interviews: InterviewEvaluationPort,
    private val events: UserEventHub,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : StaleJobHandler {
    override val name = "evaluation"

    override fun failStaleJobs(staleBefore: Instant): Int =
        evaluations.findPendingBefore(staleBefore).count { interviewId ->
            transactions.execute {
                val evaluation = evaluations.findByInterviewIdForUpdate(interviewId) ?: return@execute false
                if (!evaluation.requestedAt.isBefore(staleBefore)) return@execute false
                val now = clock.instant()
                if (!evaluation.fail(null, now)) return@execute false
                interviews.markEvaluationFailed(interviewId, now)
                events.publish(evaluation.userId, UserEvent.statusChanged(REPORT_RESOURCE, interviewId, evaluation.status.name))
                notices.publishEvent(UserNotice(evaluation.userId, NoticeKind.REPORT_FAILED, interviewId))
                true
            } ?: false
        }
}
