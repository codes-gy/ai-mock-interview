package com.mockinterview.interview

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
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import java.sql.Timestamp
import java.time.Instant

/**
 * Issue #72: 면접 기록을 지우거나 탈퇴하면 그 면접의 스트림(`/api/interviews/{id}/stream`) 연결을 끊는다 (REQ-RET-02, 03).
 * 끊긴 뒤에는 그 면접 ID로 보내는 이벤트가 어디에도 가지 않는다.
 */
class InterviewStreamDisconnectIntegrationTest : IntegrationTest() {

    @Autowired @Qualifier("interviewStreamHub") lateinit var streamHub: UserEventHub

    @AfterEach
    fun closeStreams() = streamHub.closeAll()

    private val endedAt = Instant.parse("2026-12-04T23:00:00Z")

    private fun ready(email: String): Triple<Session, Long, Long> {
        val session = mockMvc.signupSession(email)
        val uid = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!
        return Triple(session, uid, mockMvc.registerPosting(session).postingId())
    }

    /** 끝난 면접을 직접 넣는다 (진행 중 1개 제한에 걸리지 않게) */
    private fun endedInterview(uid: Long, postingId: Long): Long = jdbc.queryForObject(
        """
        INSERT INTO interviews (user_id, job_posting_id, status, question_count, question_generation_status,
                                question_generation_requested_at, started_at, last_activity_at, ended_at)
        VALUES (?, ?, 'ABANDONED', 3, 'DONE', ?, ?, ?, ?) RETURNING id
        """.trimIndent(),
        Long::class.java,
        uid, postingId, Timestamp.from(endedAt), Timestamp.from(endedAt), Timestamp.from(endedAt), Timestamp.from(endedAt),
    )!!

    private fun open(session: Session, interviewId: Long): MvcResult =
        mockMvc.get("/api/interviews/$interviewId/stream") { cookie(session.accessCookie) }
            .andExpect { request { asyncStarted() } }.andReturn()

    /** 끊긴 연결에는 이벤트가 쌓이지 않는다 */
    private fun shouldReceiveNothingAfterward(stream: MvcResult, interviewId: Long) {
        val before = stream.response.getContentAsString(Charsets.UTF_8)
        streamHub.sendNamed(interviewId, "question-chunk", mapOf("questionId" to 1, "index" to 0, "total" to 1, "text" to "남은 조각"))
        stream.response.getContentAsString(Charsets.UTF_8) shouldBe before
    }

    @Test
    fun `REQ-RET-03 면접 기록을 지우면 그 면접의 스트림 연결을 끊고 이후 이벤트가 가지 않는다`() {
        val (session, uid, postingId) = ready("one@example.com")
        val id = endedInterview(uid, postingId)
        val kept = endedInterview(uid, postingId)
        val stream = open(session, id)
        open(session, id)
        open(session, kept)
        streamHub.connectionCount(id) shouldBe 2

        mockMvc.delete("/api/interviews/$id") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        streamHub.connectionCount(id) shouldBe 0
        shouldReceiveNothingAfterward(stream, id)
        streamHub.connectionCount(kept) shouldBe 1 // 지우지 않은 면접은 그대로
    }

    @Test
    fun `REQ-RET-03 내 데이터 전체 삭제는 내 모든 면접의 스트림을 끊고 다른 사용자의 스트림은 그대로다`() {
        val (session, uid, postingId) = ready("data@example.com")
        val ids = listOf(endedInterview(uid, postingId), endedInterview(uid, postingId))
        val streams = ids.map { open(session, it) }
        val (other, otherUid, otherPosting) = ready("other@example.com")
        val othersId = endedInterview(otherUid, otherPosting)
        open(other, othersId)

        mockMvc.delete("/api/me/data") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        ids.forEach { streamHub.connectionCount(it) shouldBe 0 }
        ids.zip(streams).forEach { (id, stream) -> shouldReceiveNothingAfterward(stream, id) }
        streamHub.connectionCount(othersId) shouldBe 1
    }

    @Test
    fun `REQ-RET-02 탈퇴하면 내 모든 면접의 스트림을 끊는다`() {
        val (session, uid, postingId) = ready("bye@example.com")
        val ids = listOf(endedInterview(uid, postingId), endedInterview(uid, postingId))
        val streams = ids.map { open(session, it) }

        mockMvc.delete("/api/me") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        ids.forEach { streamHub.connectionCount(it) shouldBe 0 }
        ids.zip(streams).forEach { (id, stream) -> shouldReceiveNothingAfterward(stream, id) }
    }

    @Test
    fun `REQ-RET-03 삭제가 거부되면(진행 중 면접, 409) 스트림 연결은 그대로다`() {
        val (session, _, postingId) = ready("busy@example.com")
        val id = mockMvc.startInterview(session, postingId, 3).json()["id"].longValue()
        open(session, id)

        mockMvc.delete("/api/interviews/$id") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 409
        mockMvc.delete("/api/me/data") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 409

        streamHub.connectionCount(id) shouldBe 1
    }
}
