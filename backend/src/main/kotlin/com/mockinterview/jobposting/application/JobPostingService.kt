package com.mockinterview.jobposting.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.ownedBy
import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.jobposting.domain.AnalysisStatus
import com.mockinterview.jobposting.domain.JobPosting
import com.mockinterview.jobposting.domain.JobPostingPolicy
import com.mockinterview.jobposting.domain.PostingUrlPolicy
import com.mockinterview.jobposting.infra.JobPostingRepository
import com.mockinterview.llm.application.AiUsageLimiter
import com.mockinterview.llm.application.InjectionGuard
import com.mockinterview.llm.application.LlmCallContext
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/**
 * 공고 등록 (ADR-017). 보통은 [url]만 받아 서버가 페이지를 읽는다. 페이지를 읽지 못했을 때만 사용자가 [rawText]에 본문을 붙여 넣어
 * 다시 보내고, 그때는 페이지를 읽지 않고 그 본문을 쓴다.
 */
data class RegisterJobPostingCommand(
    val url: String?,
    val rawText: String? = null,
    val jobRole: String? = null,
    val yearsOfExperience: Int? = null,
)

/**
 * 공고 본문에서 지시문처럼 보여 AI 분석에서 뺀 문장 수 (REQ-INJ-02, 시나리오 S4). 원문은 싣지 않는다.
 * 0이면 화면에 경고를 띄우지 않는다.
 */
data class InjectionWarningView(val blockedCount: Int)

/** 다른 모듈(이력서의 부족 역량 분석, REQ-RES-03)에 넘기는 공고 역량 */
data class PostingCompetency(val id: Long, val name: String, val description: String)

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
    /** 사용자가 넣은 공고 주소. 주소 등록 전에 본문으로 등록한 공고는 null */
    val sourceUrl: String?,
    /** 서버가 페이지에서 읽어 온 본문, 또는 읽지 못해 사용자가 붙여 넣은 본문 */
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
 * 공고를 쓰는 다른 모듈이 구현하는 포트. 면접 모듈(#9)이 구현해 "면접에 쓴 공고인지"를 알려 준다.
 * 공고 모듈이 면접 모듈에 의존하지 않도록 방향을 뒤집는다(credit의 CreditBalanceReader와 같은 방식).
 */
interface JobPostingUsage {
    fun isUsed(jobPostingId: Long): Boolean
}

/** 면접 화면에 보여 줄 공고 내용. 삭제(soft delete)한 공고도 면접에 쓴 것이면 그대로 보인다 */
data class InterviewJobPostingView(
    val id: Long,
    val rawText: String,
    val jobRole: String?,
    val yearsOfExperience: Int?,
    /** 사용자가 공고 목록에서 삭제했으면 true */
    val deleted: Boolean,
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
    private val usages: List<JobPostingUsage>,
    private val pageReader: PostingPageReader,
    private val fetchLimiter: PostingFetchLimiter,
    private val aiUsage: AiUsageLimiter,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    /**
     * 공고 등록 (REQ-JD-01, ADR-017). 페이지 읽기는 최대 몇 초 걸리므로 트랜잭션 밖에서 하고, 저장만 트랜잭션으로 묶는다.
     * 페이지를 읽지 못하거나 읽은 본문이 너무 짧으면 422 `JOB_POSTING_FETCH_FAILED`이고 아무것도 저장하지 않는다.
     * 페이지 읽기는 사용자마다 1분에 5번, 한 번에 1건까지다(넘으면 429 `RATE_LIMITED`, [PostingFetchLimiter]).
     */
    fun register(user: CurrentUser, command: RegisterJobPostingCommand): JobPostingAccepted {
        val violation = PostingUrlPolicy.violation(command.url)
            ?: command.rawText?.let(JobPostingPolicy::textViolation)
            ?: JobPostingPolicy.jobRoleViolation(command.jobRole)
            ?: JobPostingPolicy.yearsViolation(command.yearsOfExperience)
        if (violation != null) throw BusinessException(ErrorCode.VALIDATION_FAILED, violation)

        val url = PostingUrlPolicy.normalize(command.url!!)
        // 붙여 넣은 본문은 페이지를 읽지 않으므로 요청 제한에 세지 않는다
        val text = command.rawText?.let(JobPostingPolicy::normalize) ?: run {
            aiUsage.requireAnalysis(user) // 상한에 닿았으면 외부 페이지를 읽지 않고 429
            fetchLimiter.acquire(user.id).use { readPage(url) }
        }

        return transactions.execute {
            aiUsage.consumeAnalysis(user) // 429 (REQ-LLM-08)
            val posting = postings.save(
                JobPosting(
                    userId = user.id,
                    rawText = text,
                    jobRole = JobPostingPolicy.normalizeJobRole(command.jobRole),
                    yearsOfExperience = command.yearsOfExperience,
                    now = clock.instant(),
                    sourceUrl = url,
                ),
            )
            submitAnalysis(user, posting)
            accepted(posting)
        }!!
    }

    /** 공고 페이지를 읽어 본문을 얻는다. 읽지 못했거나 본문이 최소 길이보다 짧으면 422 */
    private fun readPage(url: String): String {
        val text = try {
            JobPostingPolicy.normalize(pageReader.read(PostingUrlPolicy.toUri(url)))
        } catch (e: PostingFetchException) {
            throw BusinessException(ErrorCode.JOB_POSTING_FETCH_FAILED, e.message ?: e.failure.message)
        }
        if (JobPostingPolicy.length(text) < JobPostingPolicy.MIN_TEXT_LENGTH) {
            throw BusinessException(ErrorCode.JOB_POSTING_FETCH_FAILED, PostingFetchFailure.NO_TEXT.message)
        }
        return text
    }

    /** 분석이 실패한 공고를 다시 분석한다. 대기 중이거나 완료된 공고는 409 */
    @Transactional
    fun restartAnalysis(user: CurrentUser, id: Long): JobPostingAccepted {
        val posting = postings.findByIdForUpdate(id).active().ownedBy(user) { it.userId }
        if (!posting.restartAnalysis(clock.instant())) {
            throw BusinessException(ErrorCode.INVALID_STATE, "분석에 실패한 공고만 다시 분석할 수 있습니다")
        }
        aiUsage.consumeAnalysis(user)
        submitAnalysis(user, posting)
        return accepted(posting)
    }

    @Transactional(readOnly = true)
    fun list(user: CurrentUser): List<JobPostingSummary> {
        val counts = postings.countCompetencies(user.id).associate { it.id to it.count.toInt() }
        return postings.findByUserIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(user.id).map {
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
        val posting = postings.findByIdOrNull(id).active().ownedBy(user) { it.userId }
        return JobPostingDetail(
            id = posting.id,
            sourceUrl = posting.sourceUrl,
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

    /**
     * 삭제. 면접에 쓴 공고는 목록에서만 숨기고(soft delete) 면접과 리포트에서는 계속 보이게 한다.
     * 면접에 쓰지 않은 공고는 역량과 함께 지운다. 회원 탈퇴와 데이터 삭제(#17)는 모두 지운다.
     */
    /** 역량 분석이 끝난 내 공고의 역량. 남의 공고나 없는 공고는 404, 분석이 끝나지 않았으면 409 */
    @Transactional(readOnly = true)
    fun competenciesForAnalysis(user: CurrentUser, id: Long): List<PostingCompetency> {
        val posting = postings.findByIdOrNull(id).ownedBy(user) { it.userId }
        if (posting.analysisStatus != AnalysisStatus.DONE) {
            throw BusinessException(ErrorCode.INVALID_STATE, "역량 분석이 끝난 공고로만 비교할 수 있습니다")
        }
        return posting.competencies.map { PostingCompetency(it.id, it.name, it.description) }
    }

    /** 목록에서 숨긴(soft delete) 공고를 더 쓰는 면접이 없으면 완전히 지운다 (면접 기록 삭제 뒤, REQ-RET-03) */
    @Transactional
    fun purgeIfHiddenAndUnused(id: Long) {
        val posting = postings.findByIdForUpdate(id) ?: return
        if (posting.isDeleted && usages.none { it.isUsed(posting.id) }) postings.delete(posting)
    }

    /** 내 공고를 숨긴 것까지 모두 완전히 지운다 (REQ-RET-03 데이터 삭제). 면접 기록을 먼저 지운 뒤 부른다 */
    @Transactional
    fun deleteAllFor(user: CurrentUser) {
        postings.deleteAllByUser(user.id)
    }

    @Transactional
    fun delete(user: CurrentUser, id: Long) {
        val posting = postings.findByIdForUpdate(id).active().ownedBy(user) { it.userId }
        if (usages.any { it.isUsed(posting.id) }) posting.softDelete(clock.instant()) else postings.delete(posting)
    }

    private fun accepted(posting: JobPosting) =
        JobPostingAccepted(posting.id, posting.analysisStatus, injectionWarning(posting))

    /**
     * 경고는 저장하지 않고 응답할 때마다 본문을 검사해서 만든다(마이그레이션 없음). 탐지 규칙이 바뀌면 지난 공고의 경고도 새 규칙을 따른다.
     * 탐지 기록(injection_events)은 분석 작업이 게이트웨이를 지날 때 한 번 남는다.
     */
    private fun injectionWarning(posting: JobPosting) =
        InjectionWarningView(injectionGuard.inspect(posting.rawText).blockedCount)
    /**
     * 면접 시작 전 확인 (REQ-ITV-01). 내 공고가 아니거나 삭제했으면 404, 역량 분석이 끝나지 않았으면 409.
     * 면접 시작 트랜잭션에서 부른다.
     */
    @Transactional(readOnly = true)
    fun requireUsableForInterview(user: CurrentUser, id: Long) {
        val posting = postings.findByIdOrNull(id).active().ownedBy(user) { it.userId }
        if (posting.analysisStatus != AnalysisStatus.DONE) {
            throw BusinessException(ErrorCode.INVALID_STATE, "역량 분석이 끝난 공고로만 면접을 시작할 수 있습니다")
        }
    }

    /** 면접 화면용 공고 내용. 삭제(soft delete)한 공고도 돌려준다. 면접 소유자 확인은 부르는 쪽이 이미 했다 */
    @Transactional(readOnly = true)
    fun findForInterview(userId: Long, id: Long): InterviewJobPostingView? =
        postings.findByIdOrNull(id)?.takeIf { it.userId == userId }?.let {
            InterviewJobPostingView(it.id, it.rawText, it.jobRole, it.yearsOfExperience, it.isDeleted)
        }

    /** 채점용 역량(이름, 설명, 가중치). 삭제(soft delete)한 공고도 면접에 쓴 것이면 돌려준다 (REQ-EVAL-01, 02) */
    @Transactional(readOnly = true)
    fun findCompetenciesForInterview(userId: Long, id: Long): List<CompetencyView> =
        postings.findByIdOrNull(id)?.takeIf { it.userId == userId }
            ?.competencies?.map { CompetencyView(it.id, it.name, it.description, it.weight) }
            .orEmpty()

    private fun JobPosting?.active(): JobPosting? = this?.takeUnless { it.isDeleted }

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
