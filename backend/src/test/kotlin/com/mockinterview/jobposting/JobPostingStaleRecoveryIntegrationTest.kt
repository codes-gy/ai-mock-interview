package com.mockinterview.jobposting

import com.mockinterview.common.async.StaleJobRecovery
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import java.time.Duration

/**
 * dyno 재시작으로 실행기가 사라진 작업 복구 (ADR-012 5단계).
 * 작업 실행기를 대기 모드로 두어 PENDING인 채로 멈춘 상황을 만든다.
 */
class JobPostingStaleRecoveryIntegrationTest : IntegrationTest() {

    @Autowired lateinit var recovery: StaleJobRecovery
    @Autowired lateinit var hub: UserEventHub

    @AfterEach
    fun cleanUp() = hub.closeAll()

    private fun status(id: Long) =
        jdbc.queryForObject("SELECT analysis_status FROM job_postings WHERE id = ?", String::class.java, id)

    @Test
    fun `REQ-JD-02 TECH PENDING이 4분 59초면 유지하고 정확히 5분이어도 유지하며 5분을 넘기면 FAILED`() {
        val user = mockMvc.signupSession("user@example.com")
        jobExecutor.hold()
        val id = mockMvc.registerPosting(user).postingId()

        clock.advance(Duration.ofMinutes(4).plusSeconds(59))
        recovery.recoverStaleJobs()[JobPostingStaleJobHandlerName] shouldBe 0
        status(id) shouldBe "PENDING"

        clock.advance(Duration.ofSeconds(1)) // 정확히 5분
        recovery.recoverStaleJobs()[JobPostingStaleJobHandlerName] shouldBe 0
        status(id) shouldBe "PENDING"

        clock.advance(Duration.ofMillis(1))
        recovery.recoverStaleJobs()[JobPostingStaleJobHandlerName] shouldBe 1
        status(id) shouldBe "FAILED"
    }

    @Test
    fun `REQ-JD-02 TECH 복구를 두 번 실행해도 결과가 같다 (멱등)`() {
        val user = mockMvc.signupSession("user@example.com")
        jobExecutor.hold()
        val stale = mockMvc.registerPosting(user).postingId()
        clock.advance(Duration.ofMinutes(3))
        val fresh = mockMvc.registerPosting(user).postingId()
        clock.advance(Duration.ofMinutes(3)) // stale: 6분, fresh: 3분

        recovery.recoverStaleJobs()[JobPostingStaleJobHandlerName] shouldBe 1
        val afterFirst = jdbc.queryForList("SELECT id, analysis_status, analyzed_at FROM job_postings ORDER BY id")
        recovery.recoverStaleJobs()[JobPostingStaleJobHandlerName] shouldBe 0
        jdbc.queryForList("SELECT id, analysis_status, analyzed_at FROM job_postings ORDER BY id") shouldBe afterFirst

        status(stale) shouldBe "FAILED"
        status(fresh) shouldBe "PENDING"
    }

    @Test
    fun `REQ-JD-02 TECH 복구로 FAILED가 되면 SSE로 알리고, 늦게 끝난 원래 작업의 결과는 버린다`() {
        val user = mockMvc.signupSession("user@example.com")
        val stream = mockMvc.get("/api/events") { cookie(user.accessCookie) }.andReturn()
        jobExecutor.hold()
        val id = mockMvc.registerPosting(user).postingId()
        clock.advance(Duration.ofMinutes(6))

        recovery.recoverStaleJobs()

        stream.response.contentAsString shouldContain """"resourceId":$id"""
        stream.response.contentAsString shouldContain """"status":"FAILED""""

        jobExecutor.runQueued() // 멈춰 있던 작업이 뒤늦게 실행됨
        status(id) shouldBe "FAILED"
        jdbc.queryForObject("SELECT COUNT(*) FROM competencies", Long::class.java) shouldBe 0L
    }

    @Test
    fun `REQ-JD-02 완료되거나 실패한 공고는 복구 대상이 아니다`() {
        val user = mockMvc.signupSession("user@example.com")
        val done = mockMvc.registerPosting(user).postingId() // 즉시 실행되어 DONE
        clock.advance(Duration.ofHours(1))

        recovery.recoverStaleJobs()[JobPostingStaleJobHandlerName] shouldBe 0
        status(done) shouldBe "DONE"
    }

    companion object {
        /** 공고 모듈이 등록한 StaleJobHandler의 이름 */
        const val JobPostingStaleJobHandlerName = "job-posting-analysis"
    }
}
