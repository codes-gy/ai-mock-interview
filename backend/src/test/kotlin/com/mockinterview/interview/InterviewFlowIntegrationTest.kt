package com.mockinterview.interview

import com.mockinterview.common.events.UserEventHub
import com.mockinterview.interview.InterviewSupport.ANSWER
import com.mockinterview.interview.InterviewSupport.abandon
import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.position
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.interview.InterviewSupport.submitAnswer
import com.mockinterview.interview.application.InterviewCompleted
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.event.EventListener
import org.springframework.test.web.servlet.get
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList

/** 면접 진행: 질문 생성, 답변, 꼬리 질문, 제한 시간, 멱등 제출, 이어하기, 완료 (REQ-ITV-01~08) */
@Import(InterviewFlowIntegrationTest.Config::class)
class InterviewFlowIntegrationTest : IntegrationTest() {

    /** 평가 모듈(#10)이 받을 완료 이벤트를 대신 받아 둔다 */
    class CompletedEvents {
        val received = CopyOnWriteArrayList<InterviewCompleted>()

        @EventListener
        fun on(event: InterviewCompleted) {
            received += event
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class Config {
        @Bean fun completedEvents() = CompletedEvents()
    }

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var hub: UserEventHub
    @Autowired lateinit var completed: CompletedEvents

    @BeforeEach
    fun clearEvents() = completed.received.clear()

    @AfterEach
    fun cleanUp() {
        fake.reset()
        hub.closeAll()
    }

    private fun answerCount(id: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM answers WHERE interview_id = ?", Int::class.java, id)!!

    // ───────────── REQ-ITV-01 시작 ─────────────

    @Test
    fun `REQ-ITV-01 시작하면 202로 바로 응답하고 질문 생성은 PENDING에서 시작해 끝나면 첫 질문을 보여 준다`() {
        val session = mockMvc.signupSession("user@example.com")
        val postingId = com.mockinterview.jobposting.JobPostingSupport.run { mockMvc.registerPosting(session).postingId() }
        jobExecutor.hold()

        val response = InterviewSupport.run { mockMvc.startInterview(session, postingId, 4) }

        response.status shouldBe 202
        response.getHeader("Location") shouldBe "/api/interviews/${response.json()["id"].longValue()}"
        response.json()["status"].stringValue() shouldBe "IN_PROGRESS"
        response.json()["questionGenerationStatus"].stringValue() shouldBe "PENDING"
        val id = response.json()["id"].longValue()
        val pending = mockMvc.interview(session, id)
        pending["step"].stringValue() shouldBe "GENERATING_QUESTIONS"
        pending["currentQuestion"].isNull shouldBe true

        jobExecutor.runQueued()

        val ready = mockMvc.interview(session, id)
        ready["step"].stringValue() shouldBe "ANSWERING"
        ready["questionGenerationStatus"].stringValue() shouldBe "DONE"
        ready.position() shouldBe (1 to 0)
        ready["currentQuestion"]["askedAt"].stringValue() shouldBe "2026-12-05T00:00:00Z"
        ready["currentQuestion"]["remainingMillis"].longValue() shouldBe 180_000L
        ready["currentQuestion"]["timeLimitSeconds"].longValue() shouldBe 180L
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ? AND follow_up_index = 0", Int::class.java, id) shouldBe 4
    }

    @Test
    fun `REQ-ITV-01 질문이 준비되면 SSE로 INTERVIEW 이벤트를 보낸다`() {
        val session = mockMvc.signupSession("user@example.com")
        val postingId = com.mockinterview.jobposting.JobPostingSupport.run { mockMvc.registerPosting(session).postingId() }
        val stream = mockMvc.get("/api/events") { cookie(session.accessCookie) }.andReturn()

        val id = InterviewSupport.run { mockMvc.startInterview(session, postingId).json()["id"].longValue() }

        stream.response.contentAsString shouldContain """"resourceType":"INTERVIEW","resourceId":$id,"status":"IN_PROGRESS""""
    }

    // ───────────── REQ-ITV-02, 03 답변과 꼬리 질문 ─────────────

    @Test
    fun `REQ-ITV-02 REQ-ITV-03 답변하면 저장하고 답변 내용을 바탕으로 꼬리 질문을 만든다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val first = mockMvc.interview(session, id)["currentQuestion"]
        fake.reset()

        val accepted = mockMvc.submitAnswer(session, id, first["id"].longValue())

        accepted.status shouldBe 202
        accepted.json()["skipped"].booleanValue() shouldBe false
        accepted.json()["timedOut"].booleanValue() shouldBe false
        val request = fake.receivedRequests().single()
        request.task shouldBe LlmTaskType.FOLLOW_UP_QUESTION
        request.userPrompt shouldContain "캐시를 도입했고"
        val next = mockMvc.interview(session, id)
        next.position() shouldBe (1 to 1)
        next["currentQuestion"]["text"].stringValue() shouldContain "직접 맡은 역할"
        jdbc.queryForObject("SELECT parent_id FROM questions WHERE id = ?", Long::class.java, next["currentQuestion"]["id"].longValue()) shouldBe
            first["id"].longValue()
    }

    @Test
    fun `REQ-ITV-03 꼬리 질문 생성 중에는 GENERATING_FOLLOW_UP이고 현재 질문이 없다`() {
        val (session, _, id) = mockMvc.startedInterview()
        jobExecutor.hold()

        mockMvc.answerCurrent(session, id)

        val view = mockMvc.interview(session, id)
        view["step"].stringValue() shouldBe "GENERATING_FOLLOW_UP"
        view["currentQuestion"].isNull shouldBe true
        jobExecutor.runQueued()
        mockMvc.interview(session, id).position() shouldBe (1 to 1)
    }

    @Test
    fun `REQ-ITV-03 꼬리 질문은 질문당 2회까지만 만들고 두 번째 꼬리 질문에 답하면 3회째 없이 다음 질문으로 간다`() {
        val (session, _, id) = mockMvc.startedInterview()

        mockMvc.answerCurrent(session, id)
        mockMvc.interview(session, id).position() shouldBe (1 to 1)
        mockMvc.answerCurrent(session, id)
        mockMvc.interview(session, id).position() shouldBe (1 to 2)
        fake.reset()
        mockMvc.answerCurrent(session, id)

        mockMvc.interview(session, id).position() shouldBe (2 to 0)
        fake.receivedRequests() shouldHaveSize 0 // 3회째 꼬리 질문을 요청하지도 않는다
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ? AND seq = 1", Int::class.java, id) shouldBe 3
    }

    @Test
    fun `REQ-ITV-02 빈 답변은 건너뛰기로 저장하고 꼬리 질문 없이 다음 질문으로 간다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        val accepted = mockMvc.submitAnswer(session, id, q1, text = "   ")

        accepted.status shouldBe 202
        accepted.json()["skipped"].booleanValue() shouldBe true
        mockMvc.interview(session, id).position() shouldBe (2 to 0)
        jdbc.queryForMap("SELECT skipped, text_masked FROM answers WHERE question_id = ?", q1) shouldBe mapOf("skipped" to true, "text_masked" to "")
    }

    @Test
    fun `REQ-ITV-02 답변 3,000자는 받고 3,001자는 400이며 저장하지 않는다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        val tooLong = mockMvc.submitAnswer(session, id, q1, text = "가".repeat(3_001))
        tooLong.status shouldBe 400
        tooLong.json()["code"].stringValue() shouldBe "VALIDATION_FAILED"
        answerCount(id) shouldBe 0

        mockMvc.submitAnswer(session, id, q1, text = "가".repeat(3_000)).status shouldBe 202
    }

    @Test
    fun `REQ-PII-07 REQ-ITV-02 답변은 마스킹해서 저장한다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        mockMvc.submitAnswer(session, id, q1, text = "연락은 010-1234-5678로 주세요. 캐시를 도입한 경험이 있습니다.")

        val stored = jdbc.queryForObject("SELECT text_masked FROM answers WHERE question_id = ?", String::class.java, q1)!!
        stored shouldNotContain "010-1234-5678"
        stored shouldContain "캐시를 도입한 경험"
    }

    @Test
    fun `REQ-ITV-02 지금 질문이 아닌 질문에 답하면 409 INVALID_STATE`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q2 = jdbc.queryForObject("SELECT id FROM questions WHERE interview_id = ? AND seq = 2", Long::class.java, id)!!

        val response = mockMvc.submitAnswer(session, id, q2)

        response.status shouldBe 409
        response.json()["code"].stringValue() shouldBe "INVALID_STATE"
    }

    @Test
    fun `REQ-ITV-05 Idempotency-Key 헤더가 없으면 400`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        mockMvc.submitAnswer(session, id, q1, key = null).status shouldBe 400
        answerCount(id) shouldBe 0
    }

    // ───────────── REQ-ITV-04 제한 시간 ─────────────

    @Test
    fun `REQ-ITV-04 질문을 보여 준 뒤 정확히 180초에 제출하면 정상으로 기록한다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()
        clock.advance(Duration.ofSeconds(180))
        mockMvc.interview(session, id)["currentQuestion"]["remainingMillis"].longValue() shouldBe 0L

        val response = mockMvc.submitAnswer(session, id, q1)

        response.json()["timedOut"].booleanValue() shouldBe false
        jdbc.queryForObject("SELECT timed_out FROM answers WHERE question_id = ?", Boolean::class.java, q1) shouldBe false
    }

    @Test
    fun `REQ-ITV-04 180초에서 1ms라도 지나 제출하면 거부하지 않고 시간 초과로 기록한다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()
        clock.advance(Duration.ofSeconds(180).plusMillis(1))

        val response = mockMvc.submitAnswer(session, id, q1)

        response.status shouldBe 202
        response.json()["timedOut"].booleanValue() shouldBe true
        jdbc.queryForObject("SELECT timed_out FROM answers WHERE question_id = ?", Boolean::class.java, q1) shouldBe true
    }

    @Test
    fun `REQ-ITV-04 꼬리 질문의 제한 시간은 꼬리 질문을 보여 준 시각부터 센다`() {
        val (session, _, id) = mockMvc.startedInterview()
        clock.advance(Duration.ofSeconds(100))
        mockMvc.answerCurrent(session, id)
        val followUp = mockMvc.interview(session, id)["currentQuestion"]
        followUp["askedAt"].stringValue() shouldBe Instant.parse("2026-12-05T00:01:40Z").toString()

        clock.advance(Duration.ofSeconds(180))
        mockMvc.submitAnswer(session, id, followUp["id"].longValue()).json()["timedOut"].booleanValue() shouldBe false
    }

    // ───────────── REQ-ITV-05 중복 제출 ─────────────

    @Test
    fun `REQ-ITV-05 같은 멱등 키로 다시 보내면 한 번만 처리하고 처음 결과를 돌려준다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        val first = mockMvc.submitAnswer(session, id, q1, key = "key-1")
        clock.advance(Duration.ofSeconds(5))
        val again = mockMvc.submitAnswer(session, id, q1, key = "key-1")

        again.status shouldBe 202
        again.json()["answerId"] shouldBe first.json()["answerId"]
        again.json()["submittedAt"] shouldBe first.json()["submittedAt"]
        answerCount(id) shouldBe 1
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ? AND follow_up_index = 1", Int::class.java, id) shouldBe 1
    }

    @Test
    fun `REQ-ITV-05 이미 답한 질문에 다른 키로 또 보내면 409 DUPLICATE이고 반영하지 않는다`() {
        val (session, _, id) = mockMvc.startedInterview()
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()
        mockMvc.submitAnswer(session, id, q1, key = "key-1")

        val again = mockMvc.submitAnswer(session, id, q1, key = "key-2", text = "다른 답변입니다")

        again.status shouldBe 409
        again.json()["code"].stringValue() shouldBe "DUPLICATE"
        answerCount(id) shouldBe 1
    }

    // ───────────── REQ-ITV-06 이어하기 ─────────────

    @Test
    fun `REQ-ITV-06 다시 접속하면 마지막 질문과 서버 기준 남은 시간부터 이어서 진행한다`() {
        val (session, _, id) = mockMvc.startedInterview()
        mockMvc.answerCurrent(session, id)
        mockMvc.answerCurrent(session, id)
        clock.advance(Duration.ofSeconds(70))

        val resumed = mockMvc.interview(session, id) // 새로고침, 재접속과 같다 (상태는 서버에만 있다)

        resumed["status"].stringValue() shouldBe "IN_PROGRESS"
        resumed.position() shouldBe (1 to 2)
        resumed["currentQuestion"]["remainingMillis"].longValue() shouldBe 110_000L
        resumed["answerCount"].intValue() shouldBe 2
        resumed["expiresAt"].stringValue() shouldBe "2026-12-06T00:00:00Z"
    }

    @Test
    fun `REQ-AUTH-03 다른 사용자의 면접은 조회, 답변, 포기 모두 404`() {
        val (_, _, id) = mockMvc.startedInterview("owner@example.com")
        val other = mockMvc.signupSession("other@example.com")
        val q1 = jdbc.queryForObject("SELECT id FROM questions WHERE interview_id = ? AND seq = 1", Long::class.java, id)!!

        mockMvc.get("/api/interviews/$id") { cookie(other.accessCookie) }.andReturn().response.status shouldBe 404
        mockMvc.submitAnswer(other, id, q1).status shouldBe 404
        mockMvc.abandon(other, id).status shouldBe 404
        answerCount(id) shouldBe 0
    }

    // ───────────── REQ-ITV-07, 08 종료 ─────────────

    @Test
    fun `REQ-ITV-07 마지막 질문에 답하면 COMPLETED가 되고 평가를 시작할 완료 이벤트를 낸다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)

        repeat(8) { mockMvc.answerCurrent(session, id) } // 질문 3개 x (본 질문 + 꼬리 질문 2개) 중 마지막 하나만 남김
        jobExecutor.hold() // 완료 직후를 본다 (평가 작업은 쌓아 둔다, 평가는 #10 테스트에서)
        mockMvc.answerCurrent(session, id)

        val done = mockMvc.interview(session, id)
        done["status"].stringValue() shouldBe "COMPLETED"
        done["step"].stringValue() shouldBe "ENDED"
        done["answerCount"].intValue() shouldBe 9
        done["endedAt"].isNull shouldBe false
        completed.received.map { it.interviewId } shouldBe listOf(id)
    }

    @Test
    fun `REQ-ITV-07 마지막 질문을 건너뛰어도 COMPLETED`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)

        repeat(2) { mockMvc.answerCurrent(session, id, text = "") }
        jobExecutor.hold() // 완료 직후를 본다 (평가 작업은 쌓아 둔다)
        mockMvc.answerCurrent(session, id, text = "")

        mockMvc.interview(session, id)["status"].stringValue() shouldBe "COMPLETED"
        completed.received shouldHaveSize 1
    }

    @Test
    fun `REQ-ITV-08 COMPLETED 면접에 답변하면 409 INVALID_STATE`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        repeat(3) { mockMvc.answerCurrent(session, id, text = "") }
        val q1 = jdbc.queryForObject("SELECT id FROM questions WHERE interview_id = ? AND seq = 1", Long::class.java, id)!!

        val response = mockMvc.submitAnswer(session, id, q1, text = ANSWER)

        response.status shouldBe 409
        response.json()["code"].stringValue() shouldBe "INVALID_STATE"
        mockMvc.abandon(session, id).json()["code"].stringValue() shouldBe "INVALID_STATE" // COMPLETED에서 포기도 표에 없다
    }

    @Test
    fun `REQ-ITV-05 REQ-ITV-07 마지막 답변을 같은 키로 재전송하면 완료된 뒤라도 처음 결과를 돌려준다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        repeat(2) { mockMvc.answerCurrent(session, id, text = "") }
        val last = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        val first = mockMvc.submitAnswer(session, id, last, text = "", key = "last")
        val again = mockMvc.submitAnswer(session, id, last, text = "", key = "last")

        again.status shouldBe 202
        again.json()["answerId"] shouldBe first.json()["answerId"]
        completed.received shouldHaveSize 1
    }
}
