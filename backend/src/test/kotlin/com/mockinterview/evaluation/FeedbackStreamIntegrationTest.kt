package com.mockinterview.evaluation

import com.mockinterview.common.events.UserEventHub
import com.mockinterview.evaluation.EvaluationSupport.finishWithLastSkipped
import com.mockinterview.evaluation.EvaluationSupport.reportJson
import com.mockinterview.evaluation.EvaluationSupport.retry
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * REQ-RT-01–03 평가 피드백 실시간 표시. 채점 결과가 검사를 통과해 저장된 뒤에만 질문별 피드백을 조각으로 보낸다 (Issue #16, 방식 B).
 * 면접 스트림(`/api/interviews/{id}/stream`)을 리포트 화면도 함께 쓴다.
 */
class FeedbackStreamIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var jsonMapper: JsonMapper
    @Autowired @Qualifier("interviewStreamHub") lateinit var streamHub: UserEventHub

    @BeforeEach
    fun resetFake() = fake.reset()

    @AfterEach
    fun cleanUp() {
        fake.reset()
        streamHub.closeAll()
    }

    private data class SseEvent(val name: String, val data: JsonNode)

    private fun events(stream: MvcResult): List<SseEvent> =
        stream.response.getContentAsString(Charsets.UTF_8).split("\n\n").filter { it.isNotBlank() }.mapNotNull { block ->
            val lines = block.lines()
            val name = lines.firstOrNull { it.startsWith("event:") }?.removePrefix("event:")?.trim() ?: return@mapNotNull null
            val data = lines.firstOrNull { it.startsWith("data:") }?.removePrefix("data:")?.trim() ?: return@mapNotNull null
            SseEvent(name, jsonMapper.readTree(data))
        }

    private fun open(session: Session, id: Long): MvcResult =
        mockMvc.get("/api/interviews/$id/stream") { cookie(session.accessCookie) }
            .andExpect { request { asyncStarted() } }.andReturn()

    /** 질문 번호별로 조각을 순서대로 이은 텍스트 */
    private fun streamedFeedback(stream: MvcResult): Map<Int, String> =
        events(stream).filter { it.name == "feedback-chunk" }
            .groupBy { it.data["seq"].intValue() }
            .mapValues { (_, chunks) -> chunks.sortedBy { it.data["index"].intValue() }.joinToString("") { it.data["text"].stringValue() } }

    private fun reportedFeedback(session: Session, id: Long): Map<Int, String> {
        val questions = mockMvc.reportJson(session, id)["questions"]
        return (0 until questions.size()).associate { questions[it]["seq"].intValue() to questions[it]["feedback"].stringValue() }
    }

    /** 마지막 질문을 건너뛰어 끝내고, 채점 작업을 잡아 둔다 */
    private fun finishedHeld(beforeLast: () -> Unit = {}): Pair<Session, Long> {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishWithLastSkipped(session, id) {
            jobExecutor.hold()
            beforeLast()
        }
        return session to id
    }

    @Test
    fun `REQ-RT-01 채점이 끝나면 저장된 질문별 피드백을 순서 번호가 붙은 조각으로 보낸다`() {
        val (session, id) = finishedHeld()
        val stream = open(session, id)

        jobExecutor.runQueued()

        val chunks = events(stream).filter { it.name == "feedback-chunk" }
        chunks.size shouldBeGreaterThan 3
        chunks.groupBy { it.data["seq"].intValue() }.forEach { (_, perSeq) ->
            perSeq.map { it.data["index"].intValue() } shouldBe perSeq.indices.toList()
            perSeq.forEach { it.data["total"].intValue() shouldBe perSeq.size }
        }
        streamedFeedback(stream) shouldBe reportedFeedback(session, id)
    }

    @Test
    fun `REQ-RT-02 평가가 끝난 뒤 다시 연결하면 질문별 피드백 완성본을 한 번에 다시 받는다`() {
        val (session, id) = finishedHeld()
        jobExecutor.runQueued()

        val reconnected = open(session, id)

        val snapshots = events(reconnected).filter { it.name == "feedback-snapshot" }
        snapshots.map { it.data["seq"].intValue() } shouldContainExactly listOf(1, 2, 3)
        snapshots.associate { it.data["seq"].intValue() to it.data["text"].stringValue() } shouldBe reportedFeedback(session, id)
        events(reconnected).filter { it.name == "feedback-chunk" }.shouldBeEmpty()
    }

    @Test
    fun `REQ-RT-03 채점이 실패하면 피드백을 저장하지도 보내지도 않고, 재평가에 성공하면 그때 보낸다`() {
        val (session, id) = finishedHeld { fake.useScenario(FakeLlmScenario.SERVER_ERROR, times = 3) }
        val stream = open(session, id)

        jobExecutor.runQueued()

        mockMvc.reportJson(session, id)["status"].stringValue() shouldBe "EVAL_FAILED"
        events(stream).filter { it.name.startsWith("feedback") }.shouldBeEmpty()
        jdbc.queryForObject(
            "SELECT COUNT(*) FROM evaluation_questions q JOIN evaluations e ON e.id = q.evaluation_id WHERE e.interview_id = ?",
            Int::class.java, id,
        ) shouldBe 0
        events(open(session, id)).filter { it.name.startsWith("feedback") }.shouldBeEmpty() // 실패한 평가는 완성본도 없다

        mockMvc.retry(session, id).status shouldBe 202
        jobExecutor.runQueued()

        streamedFeedback(stream) shouldBe reportedFeedback(session, id)
    }
}
