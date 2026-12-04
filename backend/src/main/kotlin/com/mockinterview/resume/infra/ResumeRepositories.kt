package com.mockinterview.resume.infra

import com.mockinterview.resume.domain.Resume
import com.mockinterview.resume.domain.ResumeGapAnalysis
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

interface ResumeRepository : JpaRepository<Resume, Long> {

    /** 데이터 삭제: 원본, 경험, 부족 역량 분석은 외래 키로 함께 지워진다 */
    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "DELETE FROM resumes WHERE user_id = :userId", nativeQuery = true)
    fun deleteAllByUser(@Param("userId") userId: Long): Int

    /** 목록은 원본 파일(최대 5MB)을 읽지 않도록 필요한 열만 꺼낸다 */
    @Query(
        """
        SELECT r.id AS id, r.title AS title, r.sourceType AS sourceType, r.analysisStatus AS analysisStatus, r.createdAt AS createdAt,
               (SELECT COUNT(e.id) FROM ResumeExperience e WHERE e.resume = r) AS experienceCount
          FROM Resume r WHERE r.userId = :userId ORDER BY r.createdAt DESC, r.id DESC
        """,
    )
    fun summaries(@Param("userId") userId: Long): List<ResumeSummaryRow>

    /** 분석 결과를 반영할 때 잠근다: 오래 멈춘 작업 복구와 동시에 상태를 바꾸지 않게 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Resume r WHERE r.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): Resume?

    interface ResumeSummaryRow {
        val id: Long
        val title: String
        val sourceType: com.mockinterview.resume.domain.ResumeSourceType
        val analysisStatus: com.mockinterview.resume.domain.ResumeAnalysisStatus
        val createdAt: Instant
        val experienceCount: Long
    }
}

interface ResumeGapAnalysisRepository : JpaRepository<ResumeGapAnalysis, Long> {
    fun findByResumeIdAndJobPostingId(resumeId: Long, jobPostingId: Long): ResumeGapAnalysis?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT g FROM ResumeGapAnalysis g WHERE g.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): ResumeGapAnalysis?
}

/**
 * 오래 멈춘 경험 추출과 부족 역량 분석을 조건부 UPDATE로 FAILED로 바꾼다 (ADR-012 5단계, 멱등).
 */
@Component
class StaleResumeUpdater(private val jdbc: JdbcTemplate) {

    data class Failed(val resumeId: Long, val userId: Long)

    fun failPendingRequestedBefore(staleBefore: Instant, now: Instant): List<Failed> {
        val at = OffsetDateTime.ofInstant(now, ZoneOffset.UTC)
        val before = OffsetDateTime.ofInstant(staleBefore, ZoneOffset.UTC)
        val resumes = jdbc.query(
            """
            UPDATE resumes SET analysis_status = 'FAILED', analyzed_at = ?
             WHERE analysis_status = 'PENDING' AND analysis_requested_at < ?
            RETURNING id, user_id
            """.trimIndent(),
            { rs, _ -> Failed(rs.getLong("id"), rs.getLong("user_id")) },
            at, before,
        )
        val gaps = jdbc.query(
            """
            UPDATE resume_gap_analyses g SET status = 'FAILED', analyzed_at = ?
              FROM resumes r
             WHERE g.resume_id = r.id AND g.status = 'PENDING' AND g.requested_at < ?
            RETURNING g.resume_id, r.user_id
            """.trimIndent(),
            { rs, _ -> Failed(rs.getLong("resume_id"), rs.getLong("user_id")) },
            at, before,
        )
        return resumes + gaps
    }
}
