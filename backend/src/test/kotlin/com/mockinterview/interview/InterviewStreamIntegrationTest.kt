package com.mockinterview.interview

import com.mockinterview.common.events.UserEventHub
import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * REQ-RT-01–03 질문 실시간 표시. 게이트웨이의 검사를 모두 통과해 저장된 질문만 조각으로 보낸다 (Issue #16, 방식 B).
 * 통합 테스트에서는 조각 사이 간격을 0으로 둔다(IntegrationTest 설정).
 */
class InterviewStreamIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var jsonMapper: JsonMapper
    @Autowired lateinit var hub: UserEventHub
    @Autowired @Qualifier("interviewStreamHub") lateinit var streamHub: UserEventHub

    @AfterEach
    fun cleanUp() {
        fake.reset()
        hub.closeAll()
        streamHub.closeAll()
    }

    private data class SseEvent(val name: String, val data: JsonNode?)

    /** SSE 본문은 브라우저처럼 항상 UTF-8로 읽는다 (MockMvc 기본값은 ISO-8859-1) */
    private fun body(stream: MvcResult): String = stream.response.getContentAsString(Charsets.UTF_8)

    private fun events(stream: MvcResult): List<SseEvent> =
        body(stream).split("\n\n").filter { it.isNotBlank() }.mapNotNull { block ->
            val lines = block.lines()
            val name = lines.firstOrNull { it.startsWith("event:") }?.removePrefix("event:")?.trim() ?: return@mapNotNull null
            val data = lines.firstOrNull { it.startsWith("data:") }?.removePrefix("data:")?.trim()
            SseEvent(name, data?.takeIf { it.startsWith("{") }?.let(jsonMapper::readTree))
        }

    /** 한 질문의 조각을 순서대로 이은 텍스트 */
    private fun streamedText(stream: MvcResult, questionId: Long): String =
        events(stream).filter { it.name == "question-chunk" && it.data!!["questionId"].longValue() == questionId }
            .sortedBy { it.data!!["index"].intValue() }
            .joinToString("") { it.data!!["text"].stringValue() }

    private fun chunkQuestionIds(stream: MvcResult) =
        events(stream).filter { it.name == "question-chunk" }.map { it.data!!["questionId"].longValue() }.distinct()

    private fun questionText(id: Long) = jdbc.queryForObject("SELECT text FROM questions WHERE id = ?", String::class.java, id)!!

    private fun open(session: Session, interviewId: Long): MvcResult =
        mockMvc.get("/api/interviews/$interviewId/stream") { cookie(session.accessCookie) }
            .andExpect { request { asyncStarted() } }.andReturn()

    private fun startHeld(email: String = "user@example.com"): Triple<Session, Long, Long> {
        val session = mockMvc.signupSession(email)
        val postingId = mockMvc.registerPosting(session).postingId()
        jobExecutor.hold()
        val interviewId = mockMvc.startInterview(session, postingId, 3).json()["id"].longValue()
        return Triple(session, postingId, interviewId)
    }

    @Test
    fun `REQ-RT-01 질문이 만들어지면 저장된 질문 텍스트를 순서 번호가 붙은 여러 조각으로 보낸다`() {
        val (session, _, interviewId) = startHeld()
        val stream = open(session, interviewId)
        stream.response.contentType!! shouldContain "text/event-stream"

        jobExecutor.runQueued()

        val questionId = mockMvc.interview(session, interviewId)["currentQuestion"]["id"].longValue()
        val chunks = events(stream).filter { it.name == "question-chunk" }
        chunks.size shouldBeGreaterThan 1
        chunks.forEach { it.data!!["total"].intValue() shouldBe chunks.size }
        chunks.map { it.data!!["index"].intValue() } shouldBe (0 until chunks.size).toList()
        streamedText(stream, questionId) shouldBe questionText(questionId)
    }

    @Test
    fun `REQ-RT-02 다시 연결하면 지금 질문의 완성본을 한 번에 다시 받는다`() {
        val (session, _, interviewId) = startHeld()
        jobExecutor.runQueued()
        val questionId = mockMvc.interview(session, interviewId)["currentQuestion"]["id"].longValue()

        val reconnected = open(session, interviewId)

        val snapshot = events(reconnected).single { it.name == "question-snapshot" }
        snapshot.data!!["questionId"].longValue() shouldBe questionId
        snapshot.data!!["text"].stringValue() shouldBe questionText(questionId)
        events(reconnected).filter { it.name == "question-chunk" }.shouldBeEmpty()
    }

    @Test
    fun `REQ-RT-01 답하면 꼬리 질문도 저장된 뒤 조각으로 보내고 같은 질문을 두 번 보내지 않는다`() {
        val (session, _, interviewId) = startHeld()
        jobExecutor.runQueued()
        val stream = open(session, interviewId)

        mockMvc.answerCurrent(session, interviewId)
        jobExecutor.runQueued()

        val followUp = mockMvc.interview(session, interviewId)["currentQuestion"]
        followUp["followUpIndex"].intValue() shouldBe 1
        streamedText(stream, followUp["id"].longValue()) shouldBe questionText(followUp["id"].longValue())
        val indexes = events(stream).filter { it.name == "question-chunk" }.map { it.data!!["questionId"].longValue() to it.data!!["index"].intValue() }
        indexes.size shouldBe indexes.toSet().size
    }

    @Test
    fun `REQ-RT-03 꼬리 질문 생성이 실패하면 꼬리 질문은 저장되지도 보내지지도 않고 다음 본 질문만 보낸다`() {
        val (session, _, interviewId) = startHeld()
        jobExecutor.runQueued()
        val first = mockMvc.interview(session, interviewId)["currentQuestion"]["id"].longValue()
        val stream = open(session, interviewId)

        fake.useScenario(FakeLlmScenario.SERVER_ERROR, times = 3) // 꼬리 질문 호출과 재시도 2회
        mockMvc.answerCurrent(session, interviewId)
        jobExecutor.runQueued()

        val next = mockMvc.interview(session, interviewId)["currentQuestion"]
        next["seq"].intValue() shouldBe 2
        next["followUpIndex"].intValue() shouldBe 0
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ? AND follow_up_index > 0", Int::class.java, interviewId) shouldBe 0
        chunkQuestionIds(stream) shouldBe listOf(next["id"].longValue())
        streamedText(stream, next["id"].longValue()) shouldBe questionText(next["id"].longValue())
        (first != next["id"].longValue()) shouldBe true
    }

    @Test
    fun `REQ-RT-03 질문 생성이 끝내 실패하면 질문 조각을 보내지 않는다`() {
        val (session, _, interviewId) = startHeld()
        val stream = open(session, interviewId)
        fake.useScenario(FakeLlmScenario.SERVER_ERROR, times = 3)

        jobExecutor.runQueued()

        mockMvc.interview(session, interviewId)["status"].stringValue() shouldBe "FAILED"
        events(stream).filter { it.name.startsWith("question") }.shouldBeEmpty()
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ?", Int::class.java, interviewId) shouldBe 0
    }

    @Test
    fun `REQ-RT-01 Heroku 55초 제한을 넘지 않도록 면접 스트림에도 heartbeat를 보낸다`() {
        val (session, _, interviewId) = startHeld()
        val stream = open(session, interviewId)

        streamHub.sendHeartbeats() shouldBe 1

        body(stream) shouldContain ":heartbeat"
    }

    @Test
    fun `REQ-AUTH-03 다른 사용자의 면접 스트림은 404, 로그인하지 않으면 401`() {
        val (_, _, interviewId) = startHeld("owner@example.com")
        val other = mockMvc.signupSession("other@example.com")

        mockMvc.get("/api/interviews/$interviewId/stream") { cookie(other.accessCookie) }.andReturn().response.status shouldBe 404
        mockMvc.get("/api/interviews/$interviewId/stream").andReturn().response.status shouldBe 401
    }
}
