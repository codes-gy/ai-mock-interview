package com.mockinterview.resume.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.ownedBy
import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.jobposting.application.JobPostingService
import com.mockinterview.llm.application.AiUsageLimiter
import com.mockinterview.llm.application.InjectionGuard
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.domain.LlmErrorType
import com.mockinterview.privacy.application.PiiMaskingService
import com.mockinterview.resume.domain.Resume
import com.mockinterview.resume.domain.ResumeAnalysisStatus
import com.mockinterview.resume.domain.ResumeGapAnalysis
import com.mockinterview.resume.domain.ResumePolicy
import com.mockinterview.resume.domain.ResumeSourceType
import com.mockinterview.resume.infra.JdbcResumeOriginalStore
import com.mockinterview.resume.infra.ResumeGapAnalysisRepository
import com.mockinterview.resume.infra.ResumeRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate
import java.time.Clock
import java.time.Instant

/** 업로드 입력. PDF와 텍스트 중 하나만 있어야 한다 */
class ResumeUpload(val fileName: String?, val file: ByteArray?, val text: String?, val title: String?)

/** 이력서 본문에서 지시문처럼 보여 AI 분석에서 뺀 문장 수 (REQ-INJ-02, S4). 0이면 경고를 띄우지 않는다 */
data class ResumeInjectionWarning(val blockedCount: Int)

data class ResumeAccepted(val id: Long, val analysisStatus: ResumeAnalysisStatus, val injectionWarning: ResumeInjectionWarning)

data class ResumeSummary(
    val id: Long,
    val title: String,
    val sourceType: ResumeSourceType,
    val analysisStatus: ResumeAnalysisStatus,
    val experienceCount: Int,
    val createdAt: Instant,
)

data class ExperienceView(val id: Long, val title: String, val description: String)

data class ResumeDetail(
    val id: Long,
    val title: String,
    val sourceType: ResumeSourceType,
    val fileName: String?,
    /** 개인정보를 가린 본문. 원문은 응답하지 않는다 (REQ-PII-07) */
    val maskedText: String,
    val analysisStatus: ResumeAnalysisStatus,
    val experiences: List<ExperienceView>,
    val createdAt: Instant,
    val analyzedAt: Instant?,
    val injectionWarning: ResumeInjectionWarning,
    /** 올린 PDF 원본을 볼 수 있는지 (REQ-RES-05). 파기했거나 예전에 글로 올린 이력서면 false */
    val originalAvailable: Boolean,
    /** 보관 기간이 지나 원본을 지운 시각 (REQ-RET-01). 지우지 않았으면 null */
    val originalPurgedAt: Instant?,
)

/** 원본 PDF (REQ-RES-05) */
class ResumeOriginal(val fileName: String, val bytes: ByteArray)

data class CompetencyEvidenceView(val competencyId: Long, val competencyName: String, val hasEvidence: Boolean, val evidence: String)

data class GapAnalysisView(
    val resumeId: Long,
    val jobPostingId: Long,
    val status: ResumeAnalysisStatus,
    /** 공고 역량마다 이력서 근거 유무 (분석이 끝나야 채워진다) */
    val competencies: List<CompetencyEvidenceView>,
    /** 근거가 없는 역량 이름 (부족 역량, REQ-RES-03) */
    val gapCompetencies: List<String>,
    val analyzedAt: Instant?,
)

/** 면접 질문 생성(REQ-RES-04)에 넘기는 이력서 정보 */
data class ResumeForInterview(val maskedText: String, val experiences: List<String>, val gapCompetencies: List<String>)

/**
 * 이력서 유스케이스 (REQ-RES-01–03). 경험 추출과 부족 역량 분석은 작업 실행기에서 한다 (ADR-012).
 *
 * 다른 모듈(면접)은 [requireUsableForInterview]로 시작 전에 확인하고, 질문 생성 작업 안에서 [forInterview]로 이력서 정보를 받는다.
 */
@Service
class ResumeService(
    private val resumes: ResumeRepository,
    private val gapAnalyses: ResumeGapAnalysisRepository,
    private val originals: JdbcResumeOriginalStore,
    private val extractor: ResumeTextExtractor,
    private val masking: PiiMaskingService,
    private val injectionGuard: InjectionGuard,
    private val jobPostings: JobPostingService,
    private val analyzer: ResumeAnalyzer,
    private val gapAnalyzer: ResumeGapAnalyzer,
    private val aiUsage: AiUsageLimiter,
    private val jobs: BackgroundJobs,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {

    @Transactional
    fun upload(user: CurrentUser, upload: ResumeUpload): ResumeAccepted {
        // 이력서는 PDF로만 받는다(ADR-016). 예전처럼 글을 함께 보내거나 글만 보내면 거부한다
        if (upload.file == null || upload.text != null) throw invalid(ResumePolicy.PDF_ONLY_MESSAGE)
        val hasFile = true
        ResumePolicy.fileSizeViolation(upload.file.size.toLong())?.let { throw invalid(it) }
        val rawText = try {
            extractor.extract(upload.file)
        } catch (e: PdfExtractionException) {
            throw invalid(e.message ?: ResumePolicy.BLANK_MESSAGE)
        }
        ResumePolicy.textViolation(rawText)?.let { throw invalid(it) }
        val text = ResumePolicy.normalize(rawText)
        aiUsage.consumeAnalysis(user) // 429 (REQ-LLM-08)
        val masked = masking.mask(text)

        val resume = resumes.save(
            Resume(
                userId = user.id,
                title = ResumePolicy.title(upload.title, upload.fileName.takeIf { hasFile }, masked),
                sourceType = if (hasFile) ResumeSourceType.PDF else ResumeSourceType.TEXT,
                fileName = upload.fileName?.takeIf { hasFile }?.take(255),
                maskedText = masked,
                now = clock.instant(),
            ),
        )
        originals.save(resume.id, upload.file, text, resume.createdAt)
        submitAnalysis(user, resume)
        return ResumeAccepted(resume.id, resume.analysisStatus, warning(resume))
    }

    @Transactional(readOnly = true)
    fun list(user: CurrentUser): List<ResumeSummary> = resumes.summaries(user.id).map {
        ResumeSummary(it.id, it.title, it.sourceType, it.analysisStatus, it.experienceCount.toInt(), it.createdAt)
    }

    @Transactional(readOnly = true)
    fun get(user: CurrentUser, id: Long): ResumeDetail {
        val resume = owned(user, id)
        return ResumeDetail(
            id = resume.id,
            title = resume.title,
            sourceType = resume.sourceType,
            fileName = resume.fileName,
            maskedText = resume.maskedText,
            analysisStatus = resume.analysisStatus,
            experiences = resume.experiences.map { ExperienceView(it.id, it.title, it.description) },
            createdAt = resume.createdAt,
            analyzedAt = resume.analyzedAt,
            injectionWarning = warning(resume),
            originalAvailable = resume.purgedAt == null && originals.hasFile(resume.id),
            originalPurgedAt = resume.purgedAt,
        )
    }

    /**
     * 내가 올린 PDF 원본 (REQ-RES-05). 본인 것만 볼 수 있고(남의 것은 404), 공용 데모 계정도 볼 수 있다(사용자 결정, ADR-016).
     * 보관 기간이 지나 지웠으면 410, 예전에 글로 올린 이력서는 원본 파일이 없어 404다.
     */
    @Transactional(readOnly = true)
    fun original(user: CurrentUser, id: Long): ResumeOriginal {
        val resume = owned(user, id)
        if (resume.purgedAt != null) throw BusinessException(ErrorCode.RESUME_ORIGINAL_PURGED)
        val bytes = originals.findFile(resume.id)
            ?: throw BusinessException(ErrorCode.NOT_FOUND, "원본 파일이 없는 이력서입니다. 글로 올린 이력서는 원본 PDF가 없습니다")
        return ResumeOriginal(resume.fileName ?: "resume.pdf", bytes)
    }

    @Transactional
    fun delete(user: CurrentUser, id: Long) = resumes.delete(owned(user, id))

    /** 내 이력서를 모두 지운다 (REQ-RET-03 데이터 삭제). 원본도 함께 지워진다 */
    @Transactional
    fun deleteAllFor(user: CurrentUser) {
        resumes.deleteAllByUser(user.id)
    }

    /** 경험 추출에 실패한 이력서를 다시 분석한다. 대기 중이거나 완료된 이력서는 409 */
    @Transactional
    fun restartAnalysis(user: CurrentUser, id: Long): ResumeAccepted {
        val resume = resumes.findByIdForUpdate(id).ownedBy(user) { it.userId }
        if (!resume.restartAnalysis(clock.instant())) {
            throw BusinessException(ErrorCode.INVALID_STATE, "분석에 실패한 이력서만 다시 분석할 수 있습니다")
        }
        aiUsage.consumeAnalysis(user)
        submitAnalysis(user, resume)
        return ResumeAccepted(resume.id, resume.analysisStatus, warning(resume))
    }

    /**
     * 부족 역량 분석 요청 (REQ-RES-03). 202로 바로 응답하고 작업 실행기에서 분석한다.
     * 같은 공고로 이미 분석 중이거나 끝났으면 그대로 돌려주고, 실패했으면 다시 분석한다.
     */
    fun requestGapAnalysis(user: CurrentUser, resumeId: Long, jobPostingId: Long): GapAnalysisView {
        val competencies = jobPostings.competenciesForAnalysis(user, jobPostingId) // 404, 409
        val analysis = transactions.execute {
            val resume = owned(user, resumeId)
            if (resume.analysisStatus != ResumeAnalysisStatus.DONE) {
                throw BusinessException(ErrorCode.INVALID_STATE, "경험 추출이 끝난 이력서로만 부족 역량을 분석할 수 있습니다")
            }
            val now = clock.instant()
            val existing = gapAnalyses.findByResumeIdAndJobPostingId(resumeId, jobPostingId)
            val target = existing ?: gapAnalyses.save(ResumeGapAnalysis(resumeId, jobPostingId, now))
            val submit = existing == null || existing.restart(now)
            if (submit) {
                aiUsage.consumeAnalysis(user) // 이미 끝난 분석을 돌려줄 때는 세지 않는다
                val id = target.id
                val requestedAt = target.requestedAt
                jobs.submitAfterCommit("resume-gap-analysis:$id") { gapAnalyzer.analyze(id, requestedAt, competencies, context(user)) }
            }
            view(target)
        }!!
        return analysis
    }

    @Transactional(readOnly = true)
    fun gapAnalysis(user: CurrentUser, resumeId: Long, jobPostingId: Long): GapAnalysisView {
        owned(user, resumeId)
        val analysis = gapAnalyses.findByResumeIdAndJobPostingId(resumeId, jobPostingId)
            ?: throw BusinessException(ErrorCode.NOT_FOUND, "이 공고로 분석한 결과가 없습니다")
        return view(analysis)
    }

    /** 면접 시작 전 확인: 내 이력서(404)이고 경험 추출이 끝났는가(409) */
    @Transactional(readOnly = true)
    fun requireUsableForInterview(user: CurrentUser, resumeId: Long) {
        if (owned(user, resumeId).analysisStatus != ResumeAnalysisStatus.DONE) {
            throw BusinessException(ErrorCode.INVALID_STATE, "경험 추출이 끝난 이력서로만 면접을 시작할 수 있습니다")
        }
    }

    /**
     * 면접 질문 생성(REQ-RES-04)에 쓸 이력서 정보. 질문 생성 작업(작업 실행기 스레드) 안에서 부른다.
     * 추출한 경험이 없으면 null(공고 기반 질문으로 진행).
     * 이 공고로 부족 역량 분석이 끝나 있지 않으면 여기서 먼저 분석한다. 끝내 실패하면 [LlmUnavailableException]
     * (면접 모듈이 질문 생성 실패와 같게 보상한다).
     */
    fun forInterview(owner: CurrentUser, resumeId: Long, jobPostingId: Long): ResumeForInterview? {
        // 경험을 하나도 찾지 못한 이력서는 이력서 기반 질문을 만들 수 없으므로 공고 기반 질문으로 진행한다(부족 역량 분석도 하지 않음)
        val hasExperiences = transactions.execute { owned(owner, resumeId).experiences.isNotEmpty() }!!
        if (!hasExperiences) return null
        val done = transactions.execute {
            gapAnalyses.findByResumeIdAndJobPostingId(resumeId, jobPostingId)?.status == ResumeAnalysisStatus.DONE
        }!!
        if (!done) {
            val competencies = jobPostings.competenciesForAnalysis(owner, jobPostingId)
            val (id, requestedAt) = transactions.execute {
                val now = clock.instant()
                val target = gapAnalyses.findByResumeIdAndJobPostingId(resumeId, jobPostingId)
                    ?: gapAnalyses.save(ResumeGapAnalysis(resumeId, jobPostingId, now))
                target.restart(now)
                target.id to target.requestedAt
            }!!
            gapAnalyzer.analyze(id, requestedAt, competencies, context(owner))
        }
        // 지연 로딩되는 경험과 판단 목록은 트랜잭션 안에서 꺼낸다
        return transactions.execute {
            val analysis = gapAnalyses.findByResumeIdAndJobPostingId(resumeId, jobPostingId)
                ?.takeIf { it.status == ResumeAnalysisStatus.DONE }
                ?: throw LlmUnavailableException(LlmTaskType.GAP_ANALYSIS, LlmErrorType.UNKNOWN)
            val resume = owned(owner, resumeId)
            ResumeForInterview(resume.maskedText, resume.experiences.map { it.summary() }, analysis.gapCompetencies)
        }!!
    }

    private fun owned(user: CurrentUser, id: Long): Resume = resumes.findByIdOrNull(id).ownedBy(user) { it.userId }

    private fun view(analysis: ResumeGapAnalysis) = GapAnalysisView(
        resumeId = analysis.resumeId,
        jobPostingId = analysis.jobPostingId,
        status = analysis.status,
        competencies = analysis.evidence.map { CompetencyEvidenceView(it.competencyId, it.competencyName, it.hasEvidence, it.evidence) },
        gapCompetencies = analysis.gapCompetencies,
        analyzedAt = analysis.analyzedAt,
    )

    /** 경고는 저장하지 않고 응답할 때마다 마스킹본을 검사해 만든다 (공고와 같은 방식, #39) */
    private fun warning(resume: Resume) = ResumeInjectionWarning(injectionGuard.inspect(resume.maskedText).blockedCount)

    /** 커밋된 뒤 작업 실행기에 제출한다. 작업 스레드에는 로그인 정보가 없으므로 호출 정보를 미리 담는다 */
    private fun submitAnalysis(user: CurrentUser, resume: Resume) {
        val id = resume.id
        val requestedAt = resume.analysisRequestedAt
        val context = context(user)
        jobs.submitAfterCommit("resume-analysis:$id") { analyzer.analyze(id, requestedAt, context) }
    }

    private fun context(user: CurrentUser) = LlmCallContext(userId = user.id, forceFake = user.isDemo)

    private fun invalid(message: String) = BusinessException(ErrorCode.VALIDATION_FAILED, message)
}
