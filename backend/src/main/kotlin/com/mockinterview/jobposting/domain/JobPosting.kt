package com.mockinterview.jobposting.domain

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

/** LLM 작업 상태 (ADR-012). `PENDING`에서 `DONE` 또는 `FAILED`로 바뀌고, 실패하면 다시 `PENDING`으로 재분석할 수 있다. */
enum class AnalysisStatus { PENDING, DONE, FAILED }

/** LLM이 추출한 역량 (저장 전) */
data class NewCompetency(val name: String, val description: String, val weight: Int)

/**
 * 채용 공고 (REQ-JD-01). 역량 추출(REQ-JD-02)은 비동기로 진행되며 상태를 [analysisStatus]가 가진다.
 *
 * 상태 변경 메서드는 바꿨으면 true, 지금 상태에서 할 수 없으면 false를 돌려준다(예외는 호출한 서비스가 고른다).
 */
@Entity
@Table(name = "job_postings")
class JobPosting(
    @Column(name = "user_id", nullable = false)
    val userId: Long,

    @Column(name = "raw_text", nullable = false, columnDefinition = "TEXT")
    val rawText: String,

    @Column(name = "job_role", length = JobPostingPolicy.MAX_JOB_ROLE_LENGTH * 2)
    val jobRole: String?,

    @Column(name = "years_of_experience")
    val yearsOfExperience: Int?,

    now: Instant,

    /** 사용자가 넣은 공고 주소 (ADR-017). 주소 등록 전에 본문으로 등록한 공고는 null */
    @Column(name = "source_url", length = PostingUrlPolicy.MAX_LENGTH)
    val sourceUrl: String? = null,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = now.dbPrecision()

    @Enumerated(EnumType.STRING)
    @Column(name = "analysis_status", nullable = false, length = 20)
    var analysisStatus: AnalysisStatus = AnalysisStatus.PENDING
        protected set

    /** 이번 분석을 요청한 시각. 오래 멈춘 작업 판단과 늦게 끝난 이전 작업 구별에 쓴다. */
    @Column(name = "analysis_requested_at", nullable = false)
    var analysisRequestedAt: Instant = now.dbPrecision()
        protected set

    /** 분석이 끝난(DONE 또는 FAILED) 시각 */
    @Column(name = "analyzed_at")
    var analyzedAt: Instant? = null
        protected set

    /** 면접에 쓴 공고를 삭제한 시각 (soft delete). 목록, 상세, 새 면접 선택에서는 숨기고 면접 화면에서는 보인다 */
    @Column(name = "deleted_at")
    var deletedAt: Instant? = null
        protected set

    val isDeleted: Boolean get() = deletedAt != null

    @OneToMany(mappedBy = "jobPosting", cascade = [CascadeType.ALL], orphanRemoval = true, fetch = FetchType.LAZY)
    @OrderBy("seq ASC")
    protected val competencyList: MutableList<Competency> = mutableListOf()

    val competencies: List<Competency> get() = competencyList.toList()

    fun completeAnalysis(extracted: List<NewCompetency>, now: Instant): Boolean {
        if (analysisStatus != AnalysisStatus.PENDING) return false
        competencyList.clear()
        extracted.forEachIndexed { i, c -> competencyList += Competency(this, i + 1, c.name, c.description, c.weight) }
        analysisStatus = AnalysisStatus.DONE
        analyzedAt = now.dbPrecision()
        return true
    }

    fun failAnalysis(now: Instant): Boolean {
        if (analysisStatus != AnalysisStatus.PENDING) return false
        analysisStatus = AnalysisStatus.FAILED
        analyzedAt = now.dbPrecision()
        return true
    }

    fun softDelete(now: Instant) {
        if (deletedAt == null) deletedAt = now.dbPrecision()
    }

    /** 실패한 분석만 다시 요청할 수 있다 */
    fun restartAnalysis(now: Instant): Boolean {
        if (analysisStatus != AnalysisStatus.FAILED) return false
        analysisStatus = AnalysisStatus.PENDING
        analysisRequestedAt = now.dbPrecision()
        analyzedAt = null
        return true
    }
}

/** PostgreSQL TIMESTAMPTZ는 마이크로초까지 저장한다. 저장 전후 값이 같아야 요청 시각으로 작업을 구별할 수 있다. */
private fun Instant.dbPrecision(): Instant = truncatedTo(ChronoUnit.MICROS)

@Entity
@Table(name = "competencies")
class Competency(
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "job_posting_id", nullable = false)
    val jobPosting: JobPosting,

    /** 공고 안에서의 순서 (1부터) */
    @Column(nullable = false)
    val seq: Int,

    @Column(nullable = false, length = 100)
    val name: String,

    @Column(nullable = false, columnDefinition = "TEXT")
    val description: String,

    /** 중요도 0–100 (채점 가중 평균에 쓴다, REQ-EVAL-02) */
    @Column(nullable = false)
    val weight: Int,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0
}
