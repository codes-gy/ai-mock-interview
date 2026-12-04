package com.mockinterview.jobposting.infra

import com.mockinterview.jobposting.domain.JobPosting
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface JobPostingRepository : JpaRepository<JobPosting, Long> {

    /** 데이터 삭제: 숨긴 공고까지 모두 (역량, 부족 역량 분석은 외래 키로 함께 지워진다) */
    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "DELETE FROM job_postings WHERE user_id = :userId", nativeQuery = true)
    fun deleteAllByUser(@Param("userId") userId: Long): Int

    /** 목록: 삭제(soft delete)한 공고는 빼고 최신순 */
    fun findByUserIdAndDeletedAtIsNullOrderByCreatedAtDescIdDesc(userId: Long): List<JobPosting>

    /** 분석 결과를 반영할 때 잠근다: 오래 멈춘 작업 복구와 동시에 상태를 바꾸지 않게 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT p FROM JobPosting p WHERE p.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): JobPosting?

    @Query("SELECT p.id AS id, COUNT(c.id) AS count FROM JobPosting p LEFT JOIN p.competencyList c WHERE p.userId = :userId GROUP BY p.id")
    fun countCompetencies(@Param("userId") userId: Long): List<CompetencyCount>

    interface CompetencyCount {
        val id: Long
        val count: Long
    }
}

/**
 * 오래 멈춘 분석을 조건부 UPDATE로 FAILED로 바꾼다 (ADR-012, 멱등). JPA 엔티티를 거치지 않는 한 번의 문장이다.
 */
@org.springframework.stereotype.Component
class StalePostingUpdater(private val jdbc: org.springframework.jdbc.core.JdbcTemplate) {

    data class Failed(val id: Long, val userId: Long)

    fun failPendingRequestedBefore(staleBefore: Instant, now: Instant): List<Failed> =
        jdbc.query(
            """
            UPDATE job_postings
               SET analysis_status = 'FAILED', analyzed_at = ?
             WHERE analysis_status = 'PENDING' AND analysis_requested_at < ?
            RETURNING id, user_id
            """.trimIndent(),
            { rs, _ -> Failed(rs.getLong("id"), rs.getLong("user_id")) },
            java.time.OffsetDateTime.ofInstant(now, java.time.ZoneOffset.UTC),
            java.time.OffsetDateTime.ofInstant(staleBefore, java.time.ZoneOffset.UTC),
        )
}
