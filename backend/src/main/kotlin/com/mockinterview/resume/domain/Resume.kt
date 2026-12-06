package com.mockinterview.resume.domain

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
import java.time.Instant
import java.time.temporal.ChronoUnit

/** LLM 작업 상태 (ADR-012). 경험 추출과 부족 역량 분석이 같이 쓴다 */
enum class ResumeAnalysisStatus { PENDING, DONE, FAILED }

/** 이력서를 받은 방식 */
enum class ResumeSourceType { PDF, TEXT }

/**
 * 이력서 입력 규칙 (기획서 REQ-RES-01, 7장 "PDF 5MB, 텍스트 20,000자").
 * 프론트(`features/resumes/validation.ts`)도 같은 값을 쓰지만 판단 기준은 여기다.
 */
object ResumePolicy {
    const val MAX_FILE_BYTES = 5L * 1024 * 1024
    const val MAX_TEXT_LENGTH = 20_000
    const val MAX_TITLE_LENGTH = 40

    const val FILE_SIZE_MESSAGE = "PDF는 5MB 이하여야 합니다"
    const val EMPTY_FILE_MESSAGE = "빈 파일입니다"
    const val BLANK_MESSAGE = "이력서 내용을 입력해 주세요"
    const val LENGTH_MESSAGE = "이력서 텍스트는 20,000자 이하여야 합니다"
    /** 이력서는 PDF로만 받는다 (ADR-016) */
    const val PDF_ONLY_MESSAGE = "이력서는 PDF 파일로 올려 주세요"

    fun fileSizeViolation(bytes: Long): String? = when {
        bytes <= 0 -> EMPTY_FILE_MESSAGE
        bytes > MAX_FILE_BYTES -> FILE_SIZE_MESSAGE
        else -> null
    }

    /** 저장하는 본문: 앞뒤 공백을 뺀 값. 길이도 이 값으로 센다 (보조 평면 문자도 한 글자) */
    fun normalize(text: String): String = text.trim()

    fun textViolation(text: String): String? {
        val normalized = normalize(text)
        return when {
            normalized.isEmpty() -> BLANK_MESSAGE
            normalized.codePointCount(0, normalized.length) > MAX_TEXT_LENGTH -> LENGTH_MESSAGE
            else -> null
        }
    }

    /** 제목: 입력한 제목, 없으면 파일 이름, 없으면 본문 첫 줄(40자까지) */
    fun title(requested: String?, fileName: String?, text: String): String {
        requested?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.take(100) }
        fileName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it.take(100) }
        val firstLine = text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return if (firstLine.length <= MAX_TITLE_LENGTH) firstLine else firstLine.take(MAX_TITLE_LENGTH) + "…"
    }
}

/** 추출한 경험 (저장 전) */
data class NewExperience(val title: String, val description: String)

/** 역량 하나에 대한 근거 판단 (저장 전) */
data class NewEvidence(val competencyId: Long, val competencyName: String, val hasEvidence: Boolean, val evidence: String)

/**
 * 이력서 (REQ-RES-01). 원본 파일과 원문 텍스트는 별도 표(`resume_originals`)에 두어 이 엔티티로는 읽지 않고(#17),
 * 업로드 후 30일이 지나면 지운다(REQ-RET-01, [purgedAt]).
 * 화면과 LLM에는 [maskedText]만 쓴다(REQ-PII-07). 경험 추출(REQ-RES-02)은 비동기다.
 */
@Entity
@Table(name = "resumes")
class Resume(
    @Column(name = "user_id", nullable = false)
    val userId: Long,

    @Column(nullable = false, length = 100)
    val title: String,

    @Enumerated(EnumType.STRING)
    @Column(name = "source_type", nullable = false, length = 10)
    val sourceType: ResumeSourceType,

    @Column(name = "file_name", length = 255)
    val fileName: String?,

    @Column(name = "masked_text", nullable = false, columnDefinition = "TEXT")
    val maskedText: String,

    now: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = now.dbPrecision()

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_status", nullable = false, length = 20)
    var analysisStatus: ResumeAnalysisStatus = ResumeAnalysisStatus.PENDING
        protected set

    @Column(name = "analysis_requested_at", nullable = false)
    var analysisRequestedAt: Instant = now.dbPrecision()
        protected set

    @Column(name = "analyzed_at")
    var analyzedAt: Instant? = null
        protected set

    /** 원본(파일, 원문 텍스트)을 파기한 시각 (REQ-RET-01). 마스킹본과 추출한 경험은 남는다 */
    @Column(name = "purged_at")
    var purgedAt: Instant? = null
        protected set

    @OneToMany(mappedBy = "resume", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("seq ASC")
    protected val experienceList: MutableList<ResumeExperience> = mutableListOf()

    val experiences: List<ResumeExperience> get() = experienceList.toList()

    fun completeAnalysis(extracted: List<NewExperience>, now: Instant): Boolean {
        if (analysisStatus != ResumeAnalysisStatus.PENDING) return false
        experienceList.clear()
        extracted.forEachIndexed { i, e -> experienceList += ResumeExperience(this, i + 1, e.title, e.description) }
        analysisStatus = ResumeAnalysisStatus.DONE
        analyzedAt = now.dbPrecision()
        return true
    }

    fun failAnalysis(now: Instant): Boolean {
        if (analysisStatus != ResumeAnalysisStatus.PENDING) return false
        analysisStatus = ResumeAnalysisStatus.FAILED
        analyzedAt = now.dbPrecision()
        return true
    }

    /** 실패한 분석만 다시 요청할 수 있다 */
    fun restartAnalysis(now: Instant): Boolean {
        if (analysisStatus != ResumeAnalysisStatus.FAILED) return false
        analysisStatus = ResumeAnalysisStatus.PENDING
        analysisRequestedAt = now.dbPrecision()
        analyzedAt = null
        return true
    }
}

@Entity
@Table(name = "resume_experiences")
class ResumeExperience(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "resume_id", nullable = false)
    val resume: Resume,

    @Column(nullable = false)
    val seq: Int,

    @Column(nullable = false, length = 200)
    val title: String,

    @Column(nullable = false, columnDefinition = "TEXT")
    val description: String,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    /** LLM에 넘기는 한 줄 표현 */
    fun summary(): String = "$title: $description"
}

/**
 * 이력서와 공고 한 쌍의 부족 역량 분석 (REQ-RES-03). 공고의 역량마다 이력서 경험에 근거가 있는지 남긴다.
 * 같은 쌍은 한 행이고(유일 제약), 실패하면 다시 요청할 수 있다.
 */
@Entity
@Table(name = "resume_gap_analyses")
class ResumeGapAnalysis(
    @Column(name = "resume_id", nullable = false)
    val resumeId: Long,

    @Column(name = "job_posting_id", nullable = false)
    val jobPostingId: Long,

    now: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: ResumeAnalysisStatus = ResumeAnalysisStatus.PENDING
        protected set

    @Column(name = "requested_at", nullable = false)
    var requestedAt: Instant = now.dbPrecision()
        protected set

    @Column(name = "analyzed_at")
    var analyzedAt: Instant? = null
        protected set

    @OneToMany(mappedBy = "analysis", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("seq ASC")
    protected val evidenceList: MutableList<CompetencyEvidenceEntry> = mutableListOf()

    val evidence: List<CompetencyEvidenceEntry> get() = evidenceList.toList()

    /** 근거가 없는 역량 이름 (부족 역량) */
    val gapCompetencies: List<String> get() = evidenceList.filter { !it.hasEvidence }.map { it.competencyName }

    fun complete(items: List<NewEvidence>, now: Instant): Boolean {
        if (status != ResumeAnalysisStatus.PENDING) return false
        evidenceList.clear()
        items.forEachIndexed { i, e -> evidenceList += CompetencyEvidenceEntry(this, i + 1, e.competencyId, e.competencyName, e.hasEvidence, e.evidence) }
        status = ResumeAnalysisStatus.DONE
        analyzedAt = now.dbPrecision()
        return true
    }

    fun fail(now: Instant): Boolean {
        if (status != ResumeAnalysisStatus.PENDING) return false
        status = ResumeAnalysisStatus.FAILED
        analyzedAt = now.dbPrecision()
        return true
    }

    /** 실패한 분석만 다시 요청할 수 있다. 진행 중이거나 끝난 분석은 그대로 둔다 */
    fun restart(now: Instant): Boolean {
        if (status != ResumeAnalysisStatus.FAILED) return false
        status = ResumeAnalysisStatus.PENDING
        requestedAt = now.dbPrecision()
        analyzedAt = null
        return true
    }
}

@Entity
@Table(name = "resume_competency_evidence")
class CompetencyEvidenceEntry(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "gap_analysis_id", nullable = false)
    val analysis: ResumeGapAnalysis,

    @Column(nullable = false)
    val seq: Int,

    @Column(name = "competency_id", nullable = false)
    val competencyId: Long,

    @Column(name = "competency_name", nullable = false, length = 100)
    val competencyName: String,

    @Column(name = "has_evidence", nullable = false)
    val hasEvidence: Boolean,

    @Column(nullable = false, columnDefinition = "TEXT")
    val evidence: String,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0
}

/** PostgreSQL TIMESTAMPTZ는 마이크로초까지 저장한다. 저장 전후 값이 같아야 요청 시각으로 작업을 구별할 수 있다. */
private fun Instant.dbPrecision(): Instant = truncatedTo(ChronoUnit.MICROS)
