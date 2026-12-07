package com.mockinterview.jobposting.application

import org.springframework.context.ApplicationEventPublisher
import com.mockinterview.common.events.UserNotice
import com.mockinterview.common.events.NoticeKind
import com.mockinterview.common.async.StaleJobHandler
import com.mockinterview.common.events.UserEvent
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.jobposting.domain.AnalysisStatus
import com.mockinterview.jobposting.domain.NewCompetency
import com.mockinterview.jobposting.infra.JobPostingRepository
import com.mockinterview.jobposting.infra.StalePostingUpdater
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.task.CompetencyExtractionInput
import com.mockinterview.llm.application.task.CompetencyExtractionTask
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/** SSE 이벤트의 resourceType (프론트 `features/job-postings`가 같은 값을 쓴다) */
const val JOB_POSTING_RESOURCE = "JOB_POSTING"

/**
 * 역량 추출 작업 (REQ-JD-02, ADR-012 2–4단계). 작업 실행기 스레드에서 돈다.
 *
 * 1. 짧은 읽기 트랜잭션으로 입력을 꺼낸다 (LLM을 기다리는 동안 DB 연결을 잡지 않는다)
 * 2. 트랜잭션 밖에서 [LlmGateway]를 부른다 (스키마 검증으로 역량 3–8개가 보장됨, REQ-LLM-03)
 * 3. 행을 잠그고 아직 같은 요청의 `PENDING`일 때만 `DONE`(역량 저장) 또는 `FAILED`로 바꾼다
 * 4. 바뀌었으면 커밋 뒤 SSE로 알린다
 */
@Component
class JobPostingAnalyzer(
    private val postings: JobPostingRepository,
    private val gateway: LlmGateway,
    private val events: UserEventHub,
    private val notices: ApplicationEventPublisher,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun analyze(postingId: Long, requestedAt: Instant, context: LlmCallContext) {
        val input = transactions.execute {
            postings.findById(postingId).orElse(null)
                ?.takeIf { it.analysisStatus == AnalysisStatus.PENDING && it.analysisRequestedAt == requestedAt }
                ?.let { CompetencyExtractionInput(it.rawText, it.jobRole, it.yearsOfExperience) }
        } ?: return // 삭제됐거나 이미 다른 결과로 끝남

        val extracted: List<NewCompetency>? = try {
            gateway.execute(CompetencyExtractionTask, input, context).competencies
                .map { NewCompetency(it.name, it.description, it.weight) }
        } catch (e: LlmUnavailableException) {
            log.warn("역량 추출 최종 실패 postingId={} reason={}", postingId, e.reason)
            null
        } catch (e: Exception) {
            log.error("역량 추출 중 예상하지 못한 오류 postingId={}", postingId, e)
            null
        }

        transactions.executeWithoutResult {
            val posting = postings.findByIdForUpdate(postingId) ?: return@executeWithoutResult
            if (posting.analysisRequestedAt != requestedAt) return@executeWithoutResult // 재분석으로 바뀐 이전 요청
            val now = clock.instant()
            val changed = if (extracted != null) posting.completeAnalysis(extracted, now) else posting.failAnalysis(now)
            if (changed) {
                events.publish(posting.userId, UserEvent.statusChanged(JOB_POSTING_RESOURCE, posting.id, posting.analysisStatus.name))
                val kind = if (posting.analysisStatus == AnalysisStatus.DONE) NoticeKind.POSTING_ANALYZED else NoticeKind.POSTING_ANALYSIS_FAILED
                notices.publishEvent(UserNotice(posting.userId, kind, posting.id)) // 알림 (REQ-NTF-01)
            }
        }
    }
}

/** 공고 분석의 오래 멈춘 작업 복구 (ADR-012 5단계). 보상할 것은 없다(공고 분석은 이용권을 쓰지 않음). */
@Component
class JobPostingStaleJobHandler(
    private val updater: StalePostingUpdater,
    private val events: UserEventHub,
    private val notices: ApplicationEventPublisher,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : StaleJobHandler {
    override val name = "job-posting-analysis"

    override fun failStaleJobs(staleBefore: Instant): Int =
        transactions.execute {
            val failed = updater.failPendingRequestedBefore(staleBefore, clock.instant())
            failed.forEach {
                events.publish(it.userId, UserEvent.statusChanged(JOB_POSTING_RESOURCE, it.id, AnalysisStatus.FAILED.name))
                notices.publishEvent(UserNotice(it.userId, NoticeKind.POSTING_ANALYSIS_FAILED, it.id))
            }
            failed.size
        } ?: 0
}
