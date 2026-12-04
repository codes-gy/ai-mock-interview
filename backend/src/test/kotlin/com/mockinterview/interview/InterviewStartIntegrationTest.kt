package com.mockinterview.interview

import com.mockinterview.interview.InterviewSupport.abandon
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.CreditSupport.ledgerSum
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import com.mockinterview.credit.application.CreditService
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 면접 시작 조건: 이용권, 진행 중 면접, 하루 상한, 공고 상태 (REQ-ITV-01, REQ-CRD-03, REQ-LLM-06) */
class InterviewStartIntegrationTest : IntegrationTest() {

    private fun userId(email: String = "user@example.com") =
        jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!

    @Autowired lateinit var credits: CreditService

    /** 다른 면접(가상의 ID)으로 이용권을 써서 잔액을 [leave]개로 만든다. 원장과 잔액이 함께 맞는다 */
    private fun drain(uid: Long, leave: Int) {
        var n = 0L
        while (credits.balance(uid) > leave) credits.deductForInterview(uid, 900_000L + uid * 100 + n++)
    }

    /** 시계를 크게 옮긴 뒤에는 액세스 토큰(15분)이 만료되므로 다시 로그인한다 */
    private fun relogin(email: String = "user@example.com") = com.mockinterview.support.AuthSupport.run { mockMvc.login(email).session() }

    private fun interviewCount() = jdbc.queryForObject("SELECT COUNT(*) FROM interviews", Int::class.java)!!

    private fun ready(email: String = "user@example.com"): Pair<Session, Long> {
        val session = mockMvc.signupSession(email)
        return session to mockMvc.registerPosting(session).postingId()
    }

    @Test
    fun `REQ-ITV-01 REQ-CRD-03 시작하면 이용권 1개를 차감하고 원장에 USE를 남긴다`() {
        val (_, _, id) = mockMvc.startedInterview()

        jdbc.walletBalance(userId()) shouldBe 2
        jdbc.queryForObject("SELECT amount FROM credit_ledger WHERE type = 'USE' AND interview_id = ?", Int::class.java, id) shouldBe -1
    }

    @Test
    fun `REQ-ITV-01 질문 수를 정하지 않으면 기본 5개, 3개와 10개는 허용, 2개와 11개는 400`() {
        val (session, postingId) = ready()

        val id = mockMvc.startInterview(session, postingId, questionCount = null).json()["id"].longValue()
        mockMvc.interview(session, id)["questionCount"].intValue() shouldBe 5
        mockMvc.abandon(session, id)

        listOf(2, 11).forEach { mockMvc.startInterview(session, postingId, it).status shouldBe 400 }
        val three = mockMvc.startInterview(session, postingId, 3).json()["id"].longValue()
        mockMvc.abandon(session, three)
        mockMvc.startInterview(session, postingId, 10).status shouldBe 202
        interviewCount() shouldBe 3
    }

    @Test
    fun `REQ-ITV-01 REQ-CRD-03 이용권이 0개면 402이고 면접이 만들어지지 않는다`() {
        val (session, postingId) = ready()
        drain(userId(), leave = 0)

        val response = mockMvc.startInterview(session, postingId)

        response.status shouldBe 402
        response.json()["code"].stringValue() shouldBe "CREDIT_INSUFFICIENT"
        interviewCount() shouldBe 0
        jdbc.walletBalance(userId()) shouldBe 0
    }

    @Test
    fun `REQ-ITV-01 이미 진행 중인 면접이 있으면 409이고 이용권을 차감하지 않는다`() {
        val (session, postingId, _) = mockMvc.startedInterview()

        val response = mockMvc.startInterview(session, postingId)

        response.status shouldBe 409
        response.json()["code"].stringValue() shouldBe "INVALID_STATE"
        response.json()["detail"].stringValue() shouldContain "진행 중인 면접"
        interviewCount() shouldBe 1
        jdbc.walletBalance(userId()) shouldBe 2
    }

    @Test
    fun `REQ-ITV-01 진행 중인 면접을 포기하면 새 면접을 시작할 수 있다`() {
        val (session, postingId, id) = mockMvc.startedInterview()
        mockMvc.abandon(session, id).status shouldBe 200

        mockMvc.startInterview(session, postingId).status shouldBe 202
    }

    @Test
    fun `REQ-ITV-01 데모 계정도 진행 중 면접은 1개만 허용한다`() {
        val demo = com.mockinterview.support.AuthSupport.run {
            mockMvc.post("/api/auth/demo").andReturn().response.session()
        }
        val postingId = mockMvc.registerPosting(demo).postingId()
        mockMvc.startInterview(demo, postingId).status shouldBe 202

        mockMvc.startInterview(demo, postingId).status shouldBe 409
    }

    @Test
    fun `REQ-ITV-01 역량 분석이 끝나지 않은 공고로는 시작할 수 없다 (409)`() {
        val session = mockMvc.signupSession("user@example.com")
        jobExecutor.hold()
        val pending = mockMvc.registerPosting(session).postingId()
        jobExecutor.reset()

        mockMvc.startInterview(session, pending).status shouldBe 409
        interviewCount() shouldBe 0
    }

    @Test
    fun `REQ-AUTH-03 REQ-ITV-01 다른 사용자의 공고나 없는 공고로는 시작할 수 없다 (404)`() {
        val (_, ownerPosting) = ready("owner@example.com")
        val other = mockMvc.signupSession("other@example.com")

        mockMvc.startInterview(other, ownerPosting).status shouldBe 404
        mockMvc.startInterview(other, 999_999).status shouldBe 404
        interviewCount() shouldBe 0
    }

    // ───────────── REQ-CRD-03 동시성 (실제 PostgreSQL) ─────────────

    @Test
    fun `REQ-CRD-03 REQ-ITV-01 잔액 1개에서 동시에 두 번 시작하면 1건만 성공하고 잔액은 음수가 되지 않는다`() {
        repeat(5) { round ->
            val email = "user$round@example.com"
            val (session, postingId) = ready(email)
            val uid = userId(email)
            drain(uid, leave = 1)

            val statuses = concurrently(
                { mockMvc.startInterview(session, postingId).status },
                { mockMvc.startInterview(session, postingId).status },
            )

            statuses.count { it == 202 } shouldBe 1
            statuses.filter { it != 202 }.forEach { listOf(402, 409).contains(it) shouldBe true }
            jdbc.queryForObject("SELECT COUNT(*) FROM interviews WHERE user_id = ?", Int::class.java, uid) shouldBe 1
            jdbc.walletBalance(uid) shouldBe 0
            jdbc.ledgerSum(uid) shouldBe jdbc.walletBalance(uid)
        }
    }

    // ───────────── REQ-LLM-06 하루 시작 상한 ─────────────

    /** 오늘(또는 지정한 시각) 이미 시작한 면접을 직접 넣는다. 끝난 면접이라 진행 중 1개 제한에 걸리지 않는다 */
    private fun seedStarted(uid: Long, postingId: Long, count: Int, at: Instant, status: String = "ABANDONED") = repeat(count) {
        jdbc.update(
            """
            INSERT INTO interviews (user_id, job_posting_id, status, question_count, question_generation_status,
                                    question_generation_requested_at, started_at, last_activity_at, ended_at)
            VALUES (?, ?, ?, 3, 'DONE', ?, ?, ?, ?)
            """.trimIndent(),
            uid, postingId, status, Timestamp.from(at), Timestamp.from(at), Timestamp.from(at), Timestamp.from(at),
        )
    }

    @Test
    fun `REQ-LLM-06 오늘 9회 시작했으면 10회째는 성공한다`() {
        val (session, postingId) = ready()
        seedStarted(userId(), postingId, 9, DEFAULT_NOW)

        mockMvc.startInterview(session, postingId).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-06 오늘 10회 시작했으면 11회째는 429 RATE_LIMITED이고 이용권을 차감하지 않는다`() {
        val (session, postingId) = ready()
        seedStarted(userId(), postingId, 10, DEFAULT_NOW)

        val response = mockMvc.startInterview(session, postingId)

        response.status shouldBe 429
        response.json()["code"].stringValue() shouldBe "RATE_LIMITED"
        jdbc.walletBalance(userId()) shouldBe 3
    }

    @Test
    fun `REQ-LLM-06 시스템 실패(FAILED)한 면접은 시작 횟수에 세지 않는다 - 실패 10개가 있어도 새로 시작할 수 있다`() {
        val (session, postingId) = ready()
        seedStarted(userId(), postingId, 10, DEFAULT_NOW, status = "FAILED")

        mockMvc.startInterview(session, postingId).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-06 실패는 빼고 포기와 만료는 센다 - 포기 5개와 만료 5개면 11번째는 429, 실패가 더 있어도 같다`() {
        val (session, postingId) = ready()
        seedStarted(userId(), postingId, 5, DEFAULT_NOW, status = "ABANDONED")
        seedStarted(userId(), postingId, 5, DEFAULT_NOW, status = "EXPIRED")
        seedStarted(userId(), postingId, 3, DEFAULT_NOW, status = "FAILED")

        mockMvc.startInterview(session, postingId).status shouldBe 429
    }

    @Test
    fun `REQ-LLM-06 실패 9개와 포기 9개면 10번째 시작은 성공한다`() {
        val (session, postingId) = ready()
        seedStarted(userId(), postingId, 9, DEFAULT_NOW, status = "FAILED")
        seedStarted(userId(), postingId, 9, DEFAULT_NOW, status = "ABANDONED")

        mockMvc.startInterview(session, postingId).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-06 API로 10번 시작하고 포기하면 11번째 시작은 429`() {
        val (session, postingId) = ready()
        repeat(10) {
            val response = mockMvc.startInterview(session, postingId)
            response.status shouldBe 202
            mockMvc.abandon(session, response.json()["id"].longValue()).status shouldBe 200 // 답변 0개라 환불되어 이용권이 남는다
        }

        mockMvc.startInterview(session, postingId).status shouldBe 429
    }

    @Test
    fun `REQ-LLM-06 하루는 한국 시간 자정에 바뀐다 - 23시 59분 59초까지는 같은 날, 자정부터 새로 센다`() {
        val (session, postingId) = ready()
        // 2026-12-05 00:00 KST(= 12-04 15:00Z)에 10회
        seedStarted(userId(), postingId, 10, Instant.parse("2026-12-04T15:00:00Z"))

        clock.setTo(Instant.parse("2026-12-05T14:59:59.999Z")) // 12-05 23:59:59.999 KST
        mockMvc.startInterview(relogin(), postingId).status shouldBe 429

        clock.setTo(Instant.parse("2026-12-05T15:00:00Z")) // 12-06 00:00 KST
        mockMvc.startInterview(relogin(), postingId).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-06 UTC 자정은 날짜 경계가 아니다`() {
        val (session, postingId) = ready()
        // 2026-12-05 23:30Z = 12-06 08:30 KST에 10회, 다음 날 UTC 00:30 (= 12-06 09:30 KST, 같은 한국 날짜)
        seedStarted(userId(), postingId, 10, Instant.parse("2026-12-05T23:30:00Z"))
        clock.setTo(Instant.parse("2026-12-06T00:30:00Z"))

        mockMvc.startInterview(relogin(), postingId).status shouldBe 429
    }

    // ───────────── 공고 삭제 정책 (soft delete) ─────────────

    @Test
    fun `REQ-JD-01 REQ-ITV-06 면접에 쓴 공고를 삭제하면 목록과 상세에서는 사라지고 면접 화면에서는 공고 내용이 보인다`() {
        val (session, postingId, id) = mockMvc.startedInterview()
        val rawText = jdbc.queryForObject("SELECT raw_text FROM job_postings WHERE id = ?", String::class.java, postingId)

        mockMvc.delete("/api/job-postings/$postingId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        mockMvc.get("/api/job-postings") { cookie(session.accessCookie) }.andReturn().response.json().size() shouldBe 0
        mockMvc.get("/api/job-postings/$postingId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 404
        mockMvc.startInterview(session, postingId).status shouldBe 404 // 새 면접 선택에서도 숨김
        val posting = mockMvc.interview(session, id)["jobPosting"]
        posting["rawText"].stringValue() shouldBe rawText
        posting["deleted"].booleanValue() shouldBe true
        (jdbc.queryForObject("SELECT COUNT(*) FROM competencies WHERE job_posting_id = ?", Int::class.java, postingId)!! > 0) shouldBe true
    }

    @Test
    fun `REQ-JD-01 면접에 쓰지 않은 공고는 삭제하면 지워진다`() {
        val (session, postingId) = ready()

        mockMvc.delete("/api/job-postings/$postingId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        jdbc.queryForObject("SELECT COUNT(*) FROM job_postings", Int::class.java) shouldBe 0
    }

    @Test
    fun `REQ-JD-01 이미 삭제한 공고를 다시 삭제하면 404`() {
        val (session, postingId, _) = mockMvc.startedInterview()
        mockMvc.delete("/api/job-postings/$postingId") { cookie(session.accessCookie) }

        mockMvc.delete("/api/job-postings/$postingId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 404
    }

    private fun <T> concurrently(vararg tasks: () -> T): List<T> {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            return tasks.map { task -> pool.submit(Callable { barrier.await(10, TimeUnit.SECONDS); task() }) }
                .map { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }
}
