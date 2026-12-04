package com.mockinterview.jobposting.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.ownedBy
import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.jobposting.domain.AnalysisStatus
import com.mockinterview.jobposting.domain.JobPosting
import com.mockinterview.jobposting.domain.JobPostingPolicy
import com.mockinterview.jobposting.infra.JobPostingRepository
import com.mockinterview.llm.application.InjectionGuard
import com.mockinterview.llm.application.LlmCallContext
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

data class RegisterJobPostingCommand(val rawText: String, val jobRole: String?, val yearsOfExperience: Int?)

/**
 * 공고 본문에서 지시문처럼 보여 AI 분석에서 뺀 문장 수 (REQ-INJ-02, 시나리오 S4). 원문은 싣지 않는다.
 * 0이면 화면에 경고를 띄우지 않는다.
 */
data class InjectionWarningView(val blockedCount: Int)

/** 등록과 재분석 요청의 응답 (202 Accepted) */
data class JobPostingAccepted(
    val id: Long,
    val analysisStatus: AnalysisStatus,
    val injectionWarning: InjectionWarningView,
)

data class CompetencyView(val id: Long, val name: String, val description: String, val weight: Int)

data class JobPostingSummary(
    val id: Long,
    /** 목록에 보여 줄 본문 앞부분 */
    val excerpt: String,
    val jobRole: String?,
    val yearsOfExperience: Int?,
    val analysisStatus: AnalysisStatus,
    val competencyCount: Int,
    val createdAt: Instant,
)

data class JobPostingDetail(
    val id: Long,
    val rawText: String,
    val jobRole: String?,
    val yearsOfExperience: Int?,
    val analysisStatus: AnalysisStatus,
    val competencies: List<CompetencyView>,
    val createdAt: Instant,
    val analyzedAt: Instant?,
    val injectionWarning: InjectionWarningView,
)

/**
 * 공고 유스케이스 (REQ-JD-01, 02, 04). 역량 추출은 [JobPostingAnalyzer]가 작업 실행기에서 한다 (ADR-012).
 */
@Service
class JobPostingService(
    private val postings: JobPostingRepository,
    private val jobs: BackgroundJobs,
    private val analyzer: JobPostingAnalyzer,
    private val injectionGuard: InjectionGuard,
    private val clock: Clock,
) {
    @Transactional
    fun register(user: CurrentUser, command: RegisterJobPostingCommand): JobPostingAccepted {
        val violation = JobPostingPolicy.textViolation(command.rawText)
            ?: JobPostingPolicy.jobRoleViolation(command.jobRole)
            ?: JobPostingPolicy.yearsViolation(command.yearsOfExperience)
        if (violation != null) throw BusinessException(ErrorCode.VALIDATION_FAILED, violation)

        val posting = postings.save(
            JobPosting(
                userId = user.id,
                rawText = JobPostingPolicy.normalize(command.rawText),
                jobRole = JobPostingPolicy.normalizeJobRole(command.jobRole),
                yearsOfExperience = command.yearsOfExperience,
                now = clock.instant(),
            ),
        )
        submitAnalysis(user, posting)
        return accepted(posting)
    }

    /** 분석이 실패한 공고를 다시 분석한다. 대기 중이거나 완료된 공고는 409 */
    @Transactional
    fun restartAnalysis(user: CurrentUser, id: Long): JobPostingAccepted {
        val posting = postings.findByIdForUpdate(id).ownedBy(user) { it.userId }
        if (!posting.restartAnalysis(clock.instant())) {
            throw BusinessException(ErrorCode.INVALID_STATE, "분석에 실패한 공고만 다시 분석할 수 있습니다")
        }
        submitAnalysis(user, posting)
        return accepted(posting)
    }

    @Transactional(readOnly = true)
    fun list(user: CurrentUser): List<JobPostingSummary> {
        val counts = postings.countCompetencies(user.id).associate { it.id to it.count.toInt() }
        return postings.findByUserIdOrderByCreatedAtDescIdDesc(user.id).map {
            JobPostingSummary(
                id = it.id,
                excerpt = excerpt(it.rawText),
                jobRole = it.jobRole,
                yearsOfExperience = it.yearsOfExperience,
                analysisStatus = it.analysisStatus,
                competencyCount = counts[it.id] ?: 0,
                createdAt = it.createdAt,
            )
        }
    }

    @Transactional(readOnly = true)
    fun get(user: CurrentUser, id: Long): JobPostingDetail {
        val posting = postings.findByIdOrNull(id).ownedBy(user) { it.userId }
        return JobPostingDetail(
            id = posting.id,
            rawText = posting.rawText,
            jobRole = posting.jobRole,
            yearsOfExperience = posting.yearsOfExperience,
            analysisStatus = posting.analysisStatus,
            competencies = posting.competencies.map { CompetencyView(it.id, it.name, it.description, it.weight) },
            createdAt = posting.createdAt,
            analyzedAt = posting.analyzedAt,
            injectionWarning = injectionWarning(posting),
        )
    }

    @Transactional
    fun delete(user: CurrentUser, id: Long) {
        postings.delete(postings.findByIdOrNull(id).ownedBy(user) { it.userId })
    }

    private fun accepted(posting: JobPosting) =
        JobPostingAccepted(posting.id, posting.analysisStatus, injectionWarning(posting))

    /**
     * 경고는 저장하지 않고 응답할 때마다 본문을 검사해서 만든다(마이그레이션 없음). 탐지 규칙이 바뀌면 지난 공고의 경고도 새 규칙을 따른다.
     * 탐지 기록(injection_events)은 분석 작업이 게이트웨이를 지날 때 한 번 남는다.
     */
    private fun injectionWarning(posting: JobPosting) =
        InjectionWarningView(injectionGuard.inspect(posting.rawText).blockedCount)

    /** 커밋된 뒤 작업 실행기에 제출한다. 작업 스레드에는 로그인 정보가 없으므로 호출 정보를 미리 담는다. */
    private fun submitAnalysis(user: CurrentUser, posting: JobPosting) {
        val id = posting.id
        val requestedAt = posting.analysisRequestedAt
        val context = LlmCallContext(userId = user.id, forceFake = user.isDemo)
        jobs.submitAfterCommit("job-posting-analysis:$id") { analyzer.analyze(id, requestedAt, context) }
    }

    private fun excerpt(text: String): String {
        val firstLine = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        return if (firstLine.length <= EXCERPT_LENGTH) firstLine else firstLine.take(EXCERPT_LENGTH) + "…"
    }

    private companion object {
        const val EXCERPT_LENGTH = 60
    }
}
