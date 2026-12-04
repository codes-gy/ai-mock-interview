package com.mockinterview.interview

import com.mockinterview.common.events.UserEvent
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import java.sql.Timestamp
import java.time.Instant

/**
 * Issue #67: 면접 기록을 지워도 그날 시작한 횟수는 줄지 않는다 (REQ-LLM-06, REQ-RET-03).
 * 테스트 기준 시각 DEFAULT_NOW는 2026-12-05T00:00Z = 한국 시간 09시.
 */
class InterviewDailyLimitDeletionIntegrationTest : IntegrationTest() {

    @Autowired lateinit var hub: UserEventHub

    @AfterEach
    fun closeStreams() = hub.closeAll()

    private fun ready(email: String = "user@example.com"): Triple<Session, Long, Long> {
        val session = mockMvc.signupSession(email)
        val uid = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!
        return Triple(session, uid, mockMvc.registerPosting(session).postingId())
    }

    /** 끝난 면접을 직접 넣고 ID를 돌려준다 (진행 중 1개 제한에 걸리지 않게) */
    private fun seedStarted(uid: Long, postingId: Long, count: Int, at: Instant, status: String = "ABANDONED"): List<Long> = (1..count).map {
        jdbc.queryForObject(
            """
            INSERT INTO interviews (user_id, job_posting_id, status, question_count, question_generation_status,
                                    question_generation_requested_at, started_at, last_activity_at, ended_at)
            VALUES (?, ?, ?, 3, 'DONE', ?, ?, ?, ?) RETURNING id
            """.trimIndent(),
            Long::class.java,
            uid, postingId, status, Timestamp.from(at), Timestamp.from(at), Timestamp.from(at), Timestamp.from(at),
        )!!
    }

    private fun deleteAll(session: Session, ids: List<Long>) =
        ids.forEach { mockMvc.delete("/api/interviews/$it") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204 }

    @Test
    fun `REQ-LLM-06 REQ-RET-03 오늘 10회 시작한 기록을 모두 지워도 11번째 시작은 429다`() {
        val (session, uid, postingId) = ready()
        deleteAll(session, seedStarted(uid, postingId, 10, DEFAULT_NOW))

        val response = mockMvc.startInterview(session, postingId)

        response.status shouldBe 429
        response.json()["code"].stringValue() shouldBe "RATE_LIMITED"
    }

    @Test
    fun `REQ-LLM-06 REQ-RET-03 일부만 지워도 지운 것과 남은 것을 합쳐 센다`() {
        val (session, uid, postingId) = ready()
        val ids = seedStarted(uid, postingId, 10, DEFAULT_NOW)
        deleteAll(session, ids.take(4))

        mockMvc.startInterview(session, postingId).status shouldBe 429
    }

    @Test
    fun `REQ-LLM-06 REQ-RET-03 내 데이터 전체 삭제로도 상한을 우회할 수 없다`() {
        val (session, uid, postingId) = ready()
        seedStarted(uid, postingId, 10, DEFAULT_NOW)
        mockMvc.delete("/api/me/data") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204
        val again = mockMvc.registerPosting(session).postingId()

        mockMvc.startInterview(session, again).status shouldBe 429
    }

    @Test
    fun `REQ-LLM-06 시스템 실패(FAILED)한 면접은 지워도 여전히 세지 않는다`() {
        val (session, uid, postingId) = ready()
        deleteAll(session, seedStarted(uid, postingId, 10, DEFAULT_NOW, status = "FAILED"))

        mockMvc.startInterview(session, postingId).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-06 경계 한국 시간 자정 전에 시작한 면접은 지워도 오늘 횟수에 들어가지 않는다`() {
        val (session, uid, postingId) = ready()
        // 한국 시간 2026-12-04 23:59:59 (전날)에 10회
        deleteAll(session, seedStarted(uid, postingId, 10, Instant.parse("2026-12-04T14:59:59Z")))
        // 한국 시간 2026-12-05 00:00:00 (오늘)에 9회
        deleteAll(session, seedStarted(uid, postingId, 9, Instant.parse("2026-12-04T15:00:00Z")))

        mockMvc.startInterview(session, postingId).status shouldBe 202 // 오늘 10번째
        // 10번째 면접을 끝낸 것으로 바꿔 진행 중 1개 제한을 피하고 11번째를 시도한다
        jdbc.update("UPDATE interviews SET status = 'ABANDONED', ended_at = started_at WHERE user_id = ? AND status = 'IN_PROGRESS'", uid)
        mockMvc.startInterview(session, postingId).status shouldBe 429
    }

    // ── 함께 고칠 것: 탈퇴한 사용자의 SSE 연결 ──────────────────────

    @Test
    fun `REQ-RET-02 탈퇴하면 그 사용자의 열린 SSE 연결을 끊고 이후 이벤트는 가지 않는다`() {
        val (session, uid, _) = ready("stream@example.com")
        hub.subscribe(uid)
        hub.subscribe(uid)
        hub.connectionCount(uid) shouldBe 2

        mockMvc.delete("/api/me") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        hub.connectionCount(uid) shouldBe 0
        hub.publish(uid, UserEvent.statusChanged("RESUME", 1, "DONE")) // 연결이 없으므로 아무 데도 가지 않는다
        hub.connectionCount(uid) shouldBe 0
    }
}
