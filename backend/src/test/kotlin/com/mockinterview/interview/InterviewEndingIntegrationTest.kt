package com.mockinterview.interview

import com.mockinterview.common.async.StaleJobRecovery
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.interview.InterviewSupport.abandon
import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.position
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.interview.InterviewSupport.submitAnswer
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport.login
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.CreditSupport.ledgerSum
import com.mockinterview.support.CreditSupport.refundCount
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 실패와 보상, 포기, 만료, 오래 멈춘 작업 복구, 답변 동시 제출 (REQ-LLM-04, REQ-CRD-04, REQ-ITV-03, 05, 06, 07) */
class InterviewEndingIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var hub: UserEventHub
    @Autowired lateinit var recovery: StaleJobRecovery

    @AfterEach
    fun cleanUp() {
        fake.reset()
        hub.closeAll()
    }

    private fun userId(email: String = "user@example.com") =
        jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!

    /** 시계를 크게 옮긴 뒤에는 액세스 토큰(15분)이 만료되므로 다시 로그인한다 */
    private fun relogin(email: String = "user@example.com") = mockMvc.login(email).session()

    private fun status(id: Long) = jdbc.queryForObject("SELECT status FROM interviews WHERE id = ?", String::class.java, id)

    // ───────────── REQ-LLM-04 질문 생성 실패 ─────────────

    @Test
    fun `REQ-LLM-04 REQ-CRD-04 질문 생성이 최종 실패하면 FAILED, 이용권 원래대로, SSE로 알린다`() {
        val session = mockMvc.signupSession("user@example.com")
        val postingId = mockMvc.registerPosting(session).postingId()
        val stream = mockMvc.get("/api/events") { cookie(session.accessCookie) }.andReturn()
        fake.useScenario(FakeLlmScenario.SERVER_ERROR) // 재시도까지 모두 500

        val response = mockMvc.startInterview(session, postingId)

        response.status shouldBe 202
        val id = response.json()["id"].longValue()
        val view = mockMvc.interview(session, id)
        view["status"].stringValue() shouldBe "FAILED"
        view["questionGenerationStatus"].stringValue() shouldBe "FAILED"
        view["refunded"].booleanValue() shouldBe true
        view["step"].stringValue() shouldBe "ENDED"
        jdbc.walletBalance(userId()) shouldBe 3
        jdbc.ledgerSum(userId()) shouldBe 3
        jdbc.queryForObject("SELECT reason FROM credit_ledger WHERE type = 'REFUND' AND interview_id = ?", String::class.java, id) shouldBe "SYSTEM_FAILURE"
        stream.response.contentAsString shouldContain """"resourceType":"INTERVIEW","resourceId":$id,"status":"FAILED""""
    }

    @Test
    fun `REQ-LLM-04 질문 생성이 실패한 뒤에는 진행 중 면접이 없으므로 바로 다시 시작할 수 있다`() {
        val session = mockMvc.signupSession("user@example.com")
        val postingId = mockMvc.registerPosting(session).postingId()
        fake.useScenario(FakeLlmScenario.SERVER_ERROR, times = 3)
        mockMvc.startInterview(session, postingId)

        mockMvc.startInterview(session, postingId).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-04 TECH 질문 생성이 5분 넘게 PENDING이면 복구가 FAILED와 환불을 하고, 두 번 돌아도 환불은 1회`() {
        val session = mockMvc.signupSession("user@example.com")
        val postingId = mockMvc.registerPosting(session).postingId()
        jobExecutor.hold()
        val id = mockMvc.startInterview(session, postingId).json()["id"].longValue()

        clock.advance(Duration.ofMinutes(5))
        recovery.recoverStaleJobs()["interview-jobs"] shouldBe 0 // 정확히 5분은 유지
        status(id) shouldBe "IN_PROGRESS"

        clock.advance(Duration.ofMillis(1))
        recovery.recoverStaleJobs()["interview-jobs"] shouldBe 1
        recovery.recoverStaleJobs()["interview-jobs"] shouldBe 0
        status(id) shouldBe "FAILED"
        jdbc.refundCount(id) shouldBe 1
        jdbc.walletBalance(userId()) shouldBe 3

        jobExecutor.runQueued() // 늦게 끝난 원래 작업은 결과를 버린다
        status(id) shouldBe "FAILED"
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ?", Int::class.java, id) shouldBe 0
    }

    // ───────────── REQ-ITV-03 꼬리 질문 실패 ─────────────

    @Test
    fun `REQ-ITV-03 꼬리 질문 생성이 최종 실패하면 면접은 계속되고 꼬리 질문 없이 다음 질문으로 넘어간다 (환불 없음)`() {
        val (session, _, id) = mockMvc.startedInterview()
        fake.useScenario(FakeLlmScenario.SERVER_ERROR)

        mockMvc.answerCurrent(session, id)

        val view = mockMvc.interview(session, id)
        view["status"].stringValue() shouldBe "IN_PROGRESS"
        view.position() shouldBe (2 to 0)
        view["refunded"].booleanValue() shouldBe false
        jdbc.refundCount(id) shouldBe 0
        jdbc.walletBalance(userId()) shouldBe 2
    }

    @Test
    fun `REQ-ITV-03 REQ-ITV-07 마지막 질문의 꼬리 질문 생성이 실패하면 COMPLETED`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        repeat(2) { mockMvc.answerCurrent(session, id, text = "") }
        fake.useScenario(FakeLlmScenario.SERVER_ERROR)
        jobExecutor.hold()
        mockMvc.answerCurrent(session, id)

        jobExecutor.runNext() shouldBe true // 꼬리 질문 작업만 실행한다 (뒤이어 쌓인 평가 작업은 #10 범위)
        status(id) shouldBe "COMPLETED"
    }

    @Test
    fun `REQ-ITV-03 TECH 꼬리 질문 생성이 5분 넘게 멈추면 복구가 다음 질문으로 넘긴다`() {
        val (session, _, id) = mockMvc.startedInterview()
        jobExecutor.hold()
        mockMvc.answerCurrent(session, id)

        clock.advance(Duration.ofMinutes(5).plusMillis(1))
        recovery.recoverStaleJobs()["interview-jobs"] shouldBe 1

        val view = mockMvc.interview(session, id)
        view.position() shouldBe (2 to 0)
        view["currentQuestion"]["askedAt"].stringValue() shouldBe "2026-12-05T00:05:00.001Z"
        jobExecutor.runQueued()
        mockMvc.interview(session, id).position() shouldBe (2 to 0) // 늦게 온 꼬리 질문은 버린다
    }

    // ───────────── REQ-ITV-07, REQ-CRD-04 포기 ─────────────

    @Test
    fun `REQ-ITV-07 REQ-CRD-04 답변 0개에서 포기하면 ABANDONED이고 이용권을 돌려준다`() {
        val (session, _, id) = mockMvc.startedInterview()

        val response = mockMvc.abandon(session, id)

        response.status shouldBe 200
        response.json()["status"].stringValue() shouldBe "ABANDONED"
        response.json()["refunded"].booleanValue() shouldBe true
        jdbc.walletBalance(userId()) shouldBe 3
        jdbc.queryForObject("SELECT reason FROM credit_ledger WHERE type = 'REFUND'", String::class.java) shouldBe "ABANDONED_WITHOUT_ANSWER"
    }

    @Test
    fun `REQ-ITV-07 REQ-CRD-04 답변이 1개 이상이면 포기해도 환불하지 않는다 (건너뛰기도 답변으로 센다)`() {
        val (session, _, id) = mockMvc.startedInterview()
        mockMvc.answerCurrent(session, id, text = "")

        mockMvc.abandon(session, id).json()["refunded"].booleanValue() shouldBe false

        jdbc.refundCount(id) shouldBe 0
        jdbc.walletBalance(userId()) shouldBe 2
    }

    @Test
    fun `REQ-ITV-07 질문 생성 중에도 포기할 수 있고 늦게 온 질문은 버린다`() {
        val session = mockMvc.signupSession("user@example.com")
        val postingId = mockMvc.registerPosting(session).postingId()
        jobExecutor.hold()
        val id = mockMvc.startInterview(session, postingId).json()["id"].longValue()

        mockMvc.abandon(session, id).status shouldBe 200
        jobExecutor.runQueued()

        status(id) shouldBe "ABANDONED"
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ?", Int::class.java, id) shouldBe 0
    }

    @Test
    fun `REQ-ITV-08 REQ-CRD-04 포기한 면접을 다시 포기하면 409이고 환불은 1회뿐이다`() {
        val (session, _, id) = mockMvc.startedInterview()
        mockMvc.abandon(session, id)

        val again = mockMvc.abandon(session, id)

        again.status shouldBe 409
        again.json()["code"].stringValue() shouldBe "INVALID_STATE"
        jdbc.refundCount(id) shouldBe 1
    }

    // ───────────── REQ-ITV-06 만료 ─────────────

    @Test
    fun `REQ-ITV-06 마지막 활동 후 23시간 59분은 유지된다`() {
        val (session, _, id) = mockMvc.startedInterview()
        clock.advance(Duration.ofHours(23).plusMinutes(59))

        recovery.recoverStaleJobs()["interview-expiry"] shouldBe 0
        mockMvc.interview(relogin(), id)["status"].stringValue() shouldBe "IN_PROGRESS"
    }

    @Test
    fun `REQ-ITV-06 정확히 24시간은 유지되고 24시간을 넘기면 주기 작업이 EXPIRED로 바꾸고 답변 0개라 환불한다`() {
        val (_, _, id) = mockMvc.startedInterview()
        clock.advance(Duration.ofHours(24))
        recovery.recoverStaleJobs()["interview-expiry"] shouldBe 0
        status(id) shouldBe "IN_PROGRESS"

        clock.advance(Duration.ofMillis(1))
        recovery.recoverStaleJobs()["interview-expiry"] shouldBe 1
        recovery.recoverStaleJobs()["interview-expiry"] shouldBe 0

        status(id) shouldBe "EXPIRED"
        jdbc.refundCount(id) shouldBe 1
        jdbc.queryForObject("SELECT reason FROM credit_ledger WHERE type = 'REFUND'", String::class.java) shouldBe "EXPIRED_WITHOUT_ANSWER"
        jdbc.walletBalance(userId()) shouldBe 3
    }

    @Test
    fun `REQ-ITV-06 만료 기준은 시작이 아니라 마지막 활동 시각이다`() {
        val (session, _, id) = mockMvc.startedInterview()
        clock.advance(Duration.ofHours(20))
        mockMvc.answerCurrent(relogin(), id) // 마지막 활동
        clock.advance(Duration.ofHours(23))

        mockMvc.interview(relogin(), id)["status"].stringValue() shouldBe "IN_PROGRESS"
    }

    @Test
    fun `REQ-ITV-06 REQ-ITV-08 주기 작업 전이라도 만료 시각이 지난 면접은 조회하면 EXPIRED이고 답변은 409, 답변이 있으면 환불 없음`() {
        val (session, _, id) = mockMvc.startedInterview()
        mockMvc.answerCurrent(session, id)
        val current = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()
        clock.advance(Duration.ofHours(24).plusMinutes(1))
        val later = relogin()

        val response = mockMvc.submitAnswer(later, id, current)

        response.status shouldBe 409
        response.json()["code"].stringValue() shouldBe "INVALID_STATE"
        status(id) shouldBe "EXPIRED" // 409로 롤백되어도 만료는 남는다
        mockMvc.interview(later, id)["status"].stringValue() shouldBe "EXPIRED"
        jdbc.refundCount(id) shouldBe 0
    }

    // ───────────── REQ-ITV-05 동시 제출 (실제 PostgreSQL) ─────────────

    @Test
    fun `REQ-ITV-05 같은 질문에 다른 키로 동시에 두 번 제출하면 1건만 반영되고 다른 1건은 409`() {
        repeat(3) { round ->
            val (session, _, id) = mockMvc.startedInterview("user$round@example.com")
            val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

            val statuses = concurrently(
                { mockMvc.submitAnswer(session, id, q1, key = "a").status },
                { mockMvc.submitAnswer(session, id, q1, key = "b").status },
            )

            statuses.sorted() shouldBe listOf(202, 409)
            jdbc.queryForObject("SELECT COUNT(*) FROM answers WHERE question_id = ?", Int::class.java, q1) shouldBe 1
            jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ? AND follow_up_index = 1", Int::class.java, id) shouldBe 1
        }
    }

    @Test
    fun `REQ-ITV-05 같은 키로 동시에 두 번 제출(더블 클릭)하면 둘 다 같은 답변을 돌려주고 1건만 저장한다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        val responses = concurrently(
            { mockMvc.submitAnswer(session, id, q1, key = "same") },
            { mockMvc.submitAnswer(session, id, q1, key = "same") },
        )

        responses.map { it.status } shouldBe listOf(202, 202)
        responses.map { it.json()["answerId"].longValue() }.toSet().size shouldBe 1
        jdbc.queryForObject("SELECT COUNT(*) FROM answers WHERE question_id = ?", Int::class.java, q1) shouldBe 1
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
