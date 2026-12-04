package com.mockinterview.interview.infra

import com.mockinterview.interview.domain.Answer
import com.mockinterview.interview.domain.Interview
import com.mockinterview.interview.domain.InterviewStatus
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.sql.Timestamp
import java.time.Instant

interface InterviewRepository : JpaRepository<Interview, Long> {

    /** 상태를 바꾸기 전에 잠근다: 답변 제출, 작업 결과 반영, 복구, 만료가 같은 면접을 동시에 바꾸지 않게 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT i FROM Interview i WHERE i.id = :id")
    fun findByIdForUpdate(@Param("id") id: Long): Interview?

    fun existsByUserIdAndStatus(userId: Long, status: InterviewStatus): Boolean

    fun findByUserIdOrderByStartedAtDescIdDesc(userId: Long): List<Interview>

    fun existsByJobPostingId(jobPostingId: Long): Boolean

    /**
     * 지우기 전에 시작 기록을 남긴다 (Issue #67). 하루 시작 상한(REQ-LLM-06)이 세는 면접만(시스템 실패 FAILED 제외) 남긴다.
     * 사용자와 시작 시각만 남기고 내용은 남기지 않는다.
     */
    @org.springframework.data.jpa.repository.Modifying
    @Query(
        value = """
            INSERT INTO deleted_interview_starts (user_id, started_at)
            SELECT user_id, started_at FROM interviews WHERE id = :id AND status <> 'FAILED'
        """,
        nativeQuery = true,
    )
    fun keepStartRecord(@Param("id") id: Long): Int

    @org.springframework.data.jpa.repository.Modifying
    @Query(
        value = """
            INSERT INTO deleted_interview_starts (user_id, started_at)
            SELECT user_id, started_at FROM interviews WHERE user_id = :userId AND status <> 'FAILED'
        """,
        nativeQuery = true,
    )
    fun keepStartRecordsOfUser(@Param("userId") userId: Long): Int

    /** 지운 면접 중 구간 안에 시작한 것 (하루 시작 상한에 함께 센다) */
    @Query(
        value = "SELECT COUNT(*) FROM deleted_interview_starts WHERE user_id = :userId AND started_at >= :from AND started_at < :to",
        nativeQuery = true,
    )
    fun countDeletedStartsBetween(@Param("userId") userId: Long, @Param("from") from: Instant, @Param("to") to: Instant): Long

    /** 면접 기록 삭제 (REQ-RET-03). 질문, 답변, 답변 지표, 평가는 외래 키로 함께 지워진다 */
    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "DELETE FROM interviews WHERE id = :id", nativeQuery = true)
    fun deleteHard(@Param("id") id: Long): Int

    /** 내 면접 ID (지우기 전에 스트림을 끊을 대상을 읽는다, Issue #72) */
    @Query("SELECT i.id FROM Interview i WHERE i.userId = :userId")
    fun findIdsByUserId(@Param("userId") userId: Long): List<Long>

    @org.springframework.data.jpa.repository.Modifying
    @Query(value = "DELETE FROM interviews WHERE user_id = :userId", nativeQuery = true)
    fun deleteAllByUser(@Param("userId") userId: Long): Int

    /** 평가 복구(#53)용: 이 시각 전에 끝난 COMPLETED 면접 */
    fun findByStatusAndEndedAtBefore(status: InterviewStatus, before: Instant): List<Interview>

    /**
     * 하루 시작 상한 (REQ-LLM-06): 구간 안에 시작한 면접 수. 시스템 실패(`FAILED`)한 면접은 사용자 탓이 아니므로 세지 않고,
     * 포기와 만료를 포함한 나머지는 센다 (사용자 결정, 기획서 REQ-LLM-06)
     */
    @Query(
        "SELECT COUNT(i) FROM Interview i WHERE i.userId = :userId AND i.startedAt >= :from AND i.startedAt < :to " +
            "AND i.status <> com.mockinterview.interview.domain.InterviewStatus.FAILED",
    )
    fun countStartedBetween(@Param("userId") userId: Long, @Param("from") from: Instant, @Param("to") to: Instant): Long

    @Query("SELECT i.id FROM Interview i WHERE i.questionGenerationStatus = com.mockinterview.interview.domain.JobStatus.PENDING AND i.questionGenerationRequestedAt < :before")
    fun findGenerationPendingBefore(@Param("before") before: Instant): List<Long>

    @Query("SELECT i.id FROM Interview i WHERE i.followUpStatus = com.mockinterview.interview.domain.JobStatus.PENDING AND i.followUpRequestedAt < :before")
    fun findFollowUpPendingBefore(@Param("before") before: Instant): List<Long>

    @Query("SELECT i.id FROM Interview i WHERE i.status = com.mockinterview.interview.domain.InterviewStatus.IN_PROGRESS AND i.lastActivityAt < :before")
    fun findInProgressInactiveBefore(@Param("before") before: Instant): List<Long>
}

interface AnswerRepository : JpaRepository<Answer, Long> {
    fun findByInterviewIdAndIdempotencyKey(interviewId: Long, idempotencyKey: String): Answer?

    fun findByQuestionId(questionId: Long): Answer?

    fun findByInterviewId(interviewId: Long): List<Answer>

    fun countByInterviewId(interviewId: Long): Long
}

/**
 * 동시 요청에서 한 건만 남아야 하는 INSERT. 유일 제약 위반을 예외 대신 "0건"으로 받아 트랜잭션을 깨지 않는다.
 */
@Component
class InterviewStore(private val jdbc: JdbcTemplate) {

    /**
     * 진행 중 면접이 없을 때만 넣는다 (부분 유일 인덱스, REQ-ITV-01). 동시에 두 건이 오면 뒤의 것은 앞의 커밋을 기다린 뒤 null.
     */
    fun insertIfNoneInProgress(interview: Interview): Long? =
        jdbc.query(
            """
            INSERT INTO interviews (user_id, job_posting_id, resume_id, status, question_count,
                                    question_generation_status, question_generation_requested_at,
                                    started_at, last_activity_at, version)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0)
            ON CONFLICT (user_id) WHERE status = 'IN_PROGRESS' DO NOTHING
            RETURNING id
            """.trimIndent(),
            { rs, _ -> rs.getLong(1) },
            interview.userId,
            interview.jobPostingId,
            interview.resumeId,
            interview.status.name,
            interview.questionCount,
            interview.questionGenerationStatus.name,
            Timestamp.from(interview.questionGenerationRequestedAt),
            Timestamp.from(interview.startedAt),
            Timestamp.from(interview.lastActivityAt),
        ).singleOrNull()

    /** 질문당 하나, 면접 안에서 같은 멱등 키는 한 번만 (REQ-ITV-05). 이미 있으면 null */
    fun insertAnswer(
        interviewId: Long,
        questionId: Long,
        textMasked: String,
        skipped: Boolean,
        timedOut: Boolean,
        submittedAt: Instant,
        idempotencyKey: String,
    ): Long? =
        jdbc.query(
            """
            INSERT INTO answers (interview_id, question_id, text_masked, skipped, timed_out, submitted_at, idempotency_key)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT DO NOTHING
            RETURNING id
            """.trimIndent(),
            { rs, _ -> rs.getLong(1) },
            interviewId, questionId, textMasked, skipped, timedOut, Timestamp.from(submittedAt), idempotencyKey,
        ).singleOrNull()
}
