package com.mockinterview.resume.application

import org.springframework.context.ApplicationEventPublisher
import com.mockinterview.common.events.UserNotice
import com.mockinterview.common.events.NoticeKind
import com.mockinterview.common.async.StaleJobHandler
import com.mockinterview.common.events.UserEvent
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.jobposting.application.PostingCompetency
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.ExperienceExtractionInput
import com.mockinterview.llm.application.task.ExperienceExtractionTask
import com.mockinterview.llm.application.task.GapAnalysisInput
import com.mockinterview.llm.application.task.GapAnalysisTask
import com.mockinterview.resume.domain.NewEvidence
import com.mockinterview.resume.domain.NewExperience
import com.mockinterview.resume.domain.ResumeAnalysisStatus
import com.mockinterview.resume.infra.ResumeGapAnalysisRepository
import com.mockinterview.resume.infra.ResumeRepository
import com.mockinterview.resume.infra.StaleResumeUpdater
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/** SSE 이벤트의 resourceType (프론트 `features/resumes`가 같은 값을 쓴다). 경험 추출과 부족 역량 분석이 모두 이 값으로 알린다 */
const val RESUME_RESOURCE = "RESUME"

/**
 * 경험 추출 작업 (REQ-RES-02, ADR-012). 작업 실행기 스레드에서 돈다. 공고 역량 추출과 같은 순서다:
 * 짧은 읽기 트랜잭션, 트랜잭션 밖 LLM 호출, 행을 잠그고 같은 요청의 PENDING일 때만 반영, 커밋 뒤 SSE.
 * LLM에는 마스킹된 본문만 보낸다(게이트웨이가 한 번 더 가린다).
 */
@Component
class ResumeAnalyzer(
    private val resumes: ResumeRepository,
    private val gateway: LlmGateway,
    private val events: UserEventHub,
    private val notices: ApplicationEventPublisher,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun analyze(resumeId: Long, requestedAt: Instant, context: LlmCallContext) {
        val input = transactions.execute {
            resumes.findById(resumeId).orElse(null)
                ?.takeIf { it.analysisStatus == ResumeAnalysisStatus.PENDING && it.analysisRequestedAt == requestedAt }
                ?.let { ExperienceExtractionInput(it.maskedText) }
        } ?: return

        val extracted: List<NewExperience>? = try {
            gateway.execute(ExperienceExtractionTask, input, context).experiences.map { NewExperience(it.title, it.description) }
        } catch (e: LlmUnavailableException) {
            log.warn("경험 추출 최종 실패 resumeId={} reason={}", resumeId, e.reason)
            null
        } catch (e: Exception) {
            log.error("경험 추출 중 예상하지 못한 오류 resumeId={}", resumeId, e)
            null
        }

        transactions.executeWithoutResult {
            val resume = resumes.findByIdForUpdate(resumeId) ?: return@executeWithoutResult
            if (resume.analysisRequestedAt != requestedAt) return@executeWithoutResult
            val now = clock.instant()
            val changed = if (extracted != null) resume.completeAnalysis(extracted, now) else resume.failAnalysis(now)
            if (changed) {
                events.publish(resume.userId, UserEvent.statusChanged(RESUME_RESOURCE, resume.id, resume.analysisStatus.name))
                val kind = if (resume.analysisStatus == ResumeAnalysisStatus.DONE) NoticeKind.RESUME_ANALYZED else NoticeKind.RESUME_ANALYSIS_FAILED
                notices.publishEvent(UserNotice(resume.userId, kind, resume.id)) // 알림 (REQ-NTF-01)
            }
        }
    }
}

/**
 * 부족 역량 분석 작업 (REQ-RES-03). 공고 역량마다 이력서 경험에 근거가 있는지 LLM에 묻는다.
 * 비동기 요청(화면)과 면접 질문 생성 작업 안의 동기 호출이 함께 쓴다.
 */
@Component
class ResumeGapAnalyzer(
    private val resumes: ResumeRepository,
    private val analyses: ResumeGapAnalysisRepository,
    private val gateway: LlmGateway,
    private val events: UserEventHub,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    private data class Input(val userId: Long, val resumeId: Long, val experiences: List<String>)

    fun analyze(analysisId: Long, requestedAt: Instant, competencies: List<PostingCompetency>, context: LlmCallContext) {
        val input = transactions.execute {
            val analysis = analyses.findById(analysisId).orElse(null)
                ?.takeIf { it.status == ResumeAnalysisStatus.PENDING && it.requestedAt == requestedAt } ?: return@execute null
            val resume = resumes.findById(analysis.resumeId).orElse(null) ?: return@execute null
            Input(resume.userId, resume.id, resume.experiences.map { it.summary() })
        } ?: return

        val byName = competencies.associateBy { it.name }
        val evidence: List<NewEvidence>? = try {
            gateway.execute(GapAnalysisTask, GapAnalysisInput(competencies.map { CompetencyRef(it.name, it.description) }, input.experiences), context)
                .evidence.map { NewEvidence(byName.getValue(it.competency).id, it.competency, it.hasEvidence, it.evidence) }
        } catch (e: LlmUnavailableException) {
            log.warn("부족 역량 분석 최종 실패 analysisId={} reason={}", analysisId, e.reason)
            null
        } catch (e: Exception) {
            log.error("부족 역량 분석 중 예상하지 못한 오류 analysisId={}", analysisId, e)
            null
        }

        transactions.executeWithoutResult {
            val analysis = analyses.findByIdForUpdate(analysisId) ?: return@executeWithoutResult
            if (analysis.requestedAt != requestedAt) return@executeWithoutResult
            val now = clock.instant()
            val ordered = evidence?.sortedBy { e -> competencies.indexOfFirst { it.id == e.competencyId } }
            val changed = if (ordered != null) analysis.complete(ordered, now) else analysis.fail(now)
            if (changed) events.publish(input.userId, UserEvent.statusChanged(RESUME_RESOURCE, input.resumeId, analysis.status.name))
        }
    }
}

/** 이력서 분석의 오래 멈춘 작업 복구 (ADR-012 5단계). 보상할 것은 없다(이용권을 쓰지 않음) */
@Component
class ResumeStaleJobHandler(
    private val updater: StaleResumeUpdater,
    private val events: UserEventHub,
    private val notices: ApplicationEventPublisher,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) : StaleJobHandler {
    override val name = "resume-analysis"

    override fun failStaleJobs(staleBefore: Instant): Int =
        transactions.execute {
            val failed = updater.failPendingRequestedBefore(staleBefore, clock.instant())
            failed.forEach {
                events.publish(it.userId, UserEvent.statusChanged(RESUME_RESOURCE, it.resumeId, ResumeAnalysisStatus.FAILED.name))
                notices.publishEvent(UserNotice(it.userId, NoticeKind.RESUME_ANALYSIS_FAILED, it.resumeId))
            }
            failed.size
        } ?: 0
}
