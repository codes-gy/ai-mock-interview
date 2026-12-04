package com.mockinterview.evaluation.infra

import com.mockinterview.evaluation.domain.Evaluation
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.sql.Timestamp
import java.time.Instant

interface EvaluationRepository : JpaRepository<Evaluation, Long> {

    fun findByInterviewId(interviewId: Long): Evaluation?

    /** 성장 추적(#20)용: 이 사용자의 평가 완료 면접, 완료 순서대로 */
    fun findByUserIdAndStatusOrderByCreatedAtAscIdAsc(userId: Long, status: com.mockinterview.evaluation.domain.EvaluationStatus): List<Evaluation>

    /** 채점 결과 반영, 재평가, 복구가 같은 평가를 동시에 바꾸지 않게 잠근다 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT e FROM Evaluation e WHERE e.interviewId = :interviewId")
    fun findByInterviewIdForUpdate(@Param("interviewId") interviewId: Long): Evaluation?

    @Query("SELECT e.interviewId FROM Evaluation e WHERE e.status = com.mockinterview.evaluation.domain.EvaluationStatus.PENDING AND e.requestedAt < :before")
    fun findPendingBefore(@Param("before") before: Instant): List<Long>
}

/** 면접 하나에 평가 하나: 완료 이벤트가 두 번 와도 한 행만 남긴다 */
@Component
class EvaluationStore(private val jdbc: JdbcTemplate) {
    /** 없으면 PENDING으로 만든다. 만들었으면 true */
    fun insertPendingIfAbsent(interviewId: Long, userId: Long, now: Instant): Boolean =
        jdbc.update(
            """
            INSERT INTO evaluations (interview_id, user_id, status, requested_at, retry_count, version, created_at)
            VALUES (?, ?, 'PENDING', ?, 0, 0, ?)
            ON CONFLICT (interview_id) DO NOTHING
            """.trimIndent(),
            interviewId, userId, Timestamp.from(now), Timestamp.from(now),
        ) == 1
}
