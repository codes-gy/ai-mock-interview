package com.mockinterview.interview.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.common.async.StaleJobHandler
import com.mockinterview.interview.domain.Interview
import com.mockinterview.interview.domain.InterviewRules
import com.mockinterview.interview.domain.JobStatus
import com.mockinterview.interview.domain.NewQuestion
import com.mockinterview.interview.infra.AnswerRepository
import com.mockinterview.interview.infra.InterviewRepository
import com.mockinterview.jobposting.application.QuestionSetService
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.jobposting.application.ResumeQuestionContext
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.resume.application.ResumeService
import com.mockinterview.llm.application.task.FollowUpQuestionInput
import com.mockinterview.llm.application.task.FollowUpQuestionTask
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 질문 세트 생성 작업 (REQ-ITV-01, REQ-LLM-04, ADR-012). 작업 실행기 스레드에서 돈다.
 *
 * 1. 짧은 읽기 트랜잭션으로 입력을 꺼낸다
 * 2. 트랜잭션 밖에서 [QuestionSetService.generateQuestionSet]을 부른다 (LLM을 기다리는 동안 DB 연결을 잡지 않는다)
 * 3. 면접 행을 잠그고 아직 같은 요청의 PENDING이면 질문을 저장하고 첫 질문을 보여 준다.
 *    최종 실패면 `FAILED`와 이용권 환불을 같은 트랜잭션에서 한다
 */
@Component
class InterviewQuestionGenerator(
    private val interviews: InterviewRepository,
    private val questionSets: QuestionSetService,
    private val resumes: ResumeService,
    private val growth: com.mockinterview.growth.application.GrowthService,
    private val lifecycle: InterviewLifecycle,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private data class Input(val jobPostingId: Long, val questionCount: Int, val resumeId: Long?)

    fun generate(interviewId: Long, requestedAt: Instant, owner: CurrentUser) {
        val input = transactions.execute {
            interviews.findById(interviewId).orElse(null)
                ?.takeIf { it.questionGenerationStatus == JobStatus.PENDING && it.questionGenerationRequestedAt == requestedAt }
                ?.let { Input(it.jobPostingId, it.questionCount, it.resumeId) }
        } ?: return // 포기, 만료, 복구로 이미 끝남

        val planned: List<NewQuestion>? = try {
            // 이력서가 있으면 부족 역량 분석(없으면 여기서 먼저 함)과 경험을 받아 질문 배분에 쓴다 (REQ-RES-04)
            // 경험을 찾지 못한 이력서면 null이고 공고 기반 질문으로 진행한다
            val resume = input.resumeId
                ?.let { resumes.forInterview(owner, it, input.jobPostingId) }
                ?.let { ResumeQuestionContext(it.maskedText, it.experiences, it.gapCompetencies) }
            // 지난 면접에서 약했던 역량을 우선 넣는다 (REQ-GRW-02). 이력서 배분이 먼저이고 남은 자리에 들어간다
            val weak = growth.weakCompetencyNames(owner.id)
            questionSets.generateQuestionSet(owner, input.jobPostingId, input.questionCount, resume, weak).questions
                .map { NewQuestion(it.competencyId, it.competencyName, it.text, it.source) }
        } catch (e: LlmUnavailableException) {
            log.warn("질문 생성 최종 실패 interviewId={} reason={}", interviewId, e.reason)
            null
        } catch (e: Exception) {
            log.error("질문 생성 중 예상하지 못한 오류 interviewId={}", interviewId, e)
            null
        }

        transactions.executeWithoutResult {
            val interview = interviews.findByIdForUpdate(interviewId) ?: return@executeWithoutResult
            val now = clock.instant()
            if (planned != null) {
                if (interview.completeQuestionGeneration(planned, requestedAt, now)) lifecycle.publish(interview)
            } else {
                lifecycle.failQuestionGeneration(interview, requestedAt, now)
            }
        }
    }
}

/**
 * 꼬리 질문 생성 작업 (REQ-ITV-03, ADR-012). 작업 실행기 스레드에서 돈다.
 *
 * 최종 실패하면 면접을 실패시키지 않고 꼬리 질문 없이 다음 질문으로 넘어간다(마지막 질문이었으면 `COMPLETED`).
 * 본 질문 세트는 이미 받았으므로 면접을 계속할 수 있고, 꼬리 질문은 선택적인 단계라서다. 이용권 환불도 없다.
 */
@Component
class FollowUpQuestionGenerator(
    private val interviews: InterviewRepository,
    private val answers: AnswerRepository,
    private val gateway: LlmGateway,
    private val lifecycle: InterviewLifecycle,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun generate(interviewId: Long, requestedAt: Instant, context: LlmCallContext) {
        val input = transactions.execute {
            val interview = interviews.findById(interviewId).orElse(null)
                ?.takeIf { it.isFollowUpPending(requestedAt) } ?: return@execute null
            val answered = interview.positionQuestion ?: return@execute null
            val answer = answers.findByQuestionId(answered.id) ?: return@execute null
            FollowUpQuestionInput(competency = answered.competencyName, question = answered.text, answer = answer.textMasked)
        } ?: return

        val question: String? = try {
            gateway.execute(FollowUpQuestionTask, input, context).question
        } catch (e: LlmUnavailableException) {
            log.warn("꼬리 질문 생성 최종 실패, 다음 질문으로 넘어감 interviewId={} reason={}", interviewId, e.reason)
            null
        } catch (e: Exception) {
            log.error("꼬리 질문 생성 중 예상하지 못한 오류, 다음 질문으로 넘어감 interviewId={}", interviewId, e)
            null
        }

        transactions.executeWithoutResult {
            val interview = interviews.findByIdForUpdate(interviewId) ?: return@executeWithoutResult
            val now = clock.instant()
            if (question != null) {
                if (interview.completeFollowUp(question, requestedAt, now)) lifecycle.publish(interview)
            } else {
                interview.skipFollowUp(requestedAt, now)?.let { lifecycle.advanced(interview, it, now) }
            }
        }
    }
}

/**
 * 면접의 오래 멈춘 작업 복구 (ADR-012 5단계). 5분 넘게 PENDING인
 * - 질문 생성: `FAILED`와 이용권 환불 (환불은 멱등 키로 면접당 1회)
 * - 꼬리 질문 생성: 꼬리 질문 없이 다음 질문으로 (꼬리 질문 최종 실패와 같다)
 *
 * 행마다 잠그고 상태를 다시 확인하므로 두 번 실행하거나 정상 완료와 겹쳐도 한 번만 바뀐다.
 */
@Component
class InterviewStaleJobHandler(
    private val interviews: InterviewRepository,
    private val lifecycle: InterviewLifecycle,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : StaleJobHandler {
    override val name = "interview-jobs"

    override fun failStaleJobs(staleBefore: Instant): Int {
        var changed = 0
        interviews.findGenerationPendingBefore(staleBefore).forEach { id ->
            if (lockAnd(id) { lifecycle.failQuestionGeneration(it, null, clock.instant()) }) changed++
        }
        interviews.findFollowUpPendingBefore(staleBefore).forEach { id ->
            if (lockAnd(id) { interview ->
                    val requestedAt = interview.followUpRequestedAt
                    if (requestedAt == null || !requestedAt.isBefore(staleBefore)) return@lockAnd false
                    val now = clock.instant()
                    interview.skipFollowUp(requestedAt, now)?.let { lifecycle.advanced(interview, it, now) } != null
                }
            ) changed++
        }
        return changed
    }

    private fun lockAnd(id: Long, action: (Interview) -> Boolean): Boolean =
        transactions.execute { interviews.findByIdForUpdate(id)?.let(action) ?: false } ?: false
}

/**
 * 면접 만료 (REQ-ITV-06). 마지막 활동 후 24시간이 지난 진행 중 면접을 `EXPIRED`로 바꾸고 답변 0개면 환불한다.
 * 오래 멈춘 작업 복구와 같은 주기로 돈다([StaleJobHandler]로 등록). 만료 기준은 5분이 아니라 `app.interview.expire-after`다.
 * 조회와 답변 제출도 같은 판단을 먼저 하므로, 이 주기 작업이 늦어도 사용자에게는 정확한 시각에 만료로 보인다.
 */
@Component
class InterviewExpiryHandler(
    private val interviews: InterviewRepository,
    private val lifecycle: InterviewLifecycle,
    private val rules: InterviewRules,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : StaleJobHandler {
    override val name = "interview-expiry"

    override fun failStaleJobs(staleBefore: Instant): Int {
        val now = clock.instant()
        return interviews.findInProgressInactiveBefore(now.minus(rules.expireAfter)).count { id ->
            transactions.execute { interviews.findByIdForUpdate(id)?.let { lifecycle.expireIfDue(it, now) } ?: false } ?: false
        }
    }
}
