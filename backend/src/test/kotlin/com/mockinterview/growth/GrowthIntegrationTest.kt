package com.mockinterview.growth

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.jobposting.application.QuestionSetService
import com.mockinterview.jobposting.application.ResumeQuestionContext
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode

/**
 * 성장 추적과 약점 재출제 (기획서 6.15절 REQ-GRW-01, 02).
 * 가짜 LLM의 기본 채점은 n번째 질문에 3 + (n % 2)점(4, 3, 4)이다. 질문을 건너뛰면 1점이다.
 */
class GrowthIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var questionSets: QuestionSetService

    @BeforeEach
    fun resetBefore() = fake.reset()

    @AfterEach
    fun resetAfter() = fake.reset()

    private fun growth(session: Session): JsonNode = mockMvc.get("/api/growth") { cookie(session.accessCookie) }.andReturn().response.json()

    private fun items(node: JsonNode) = (0 until node.size()).map { node.get(it) }

    /** 같은 사용자로 면접 하나를 시작해 끝낸다. [answer]가 false면 모두 건너뛴다 */
    private fun interviewOnce(session: Session, postingId: Long, answer: Boolean): Long {
        val id = mockMvc.startInterview(session, postingId, 3).json()["id"].longValue()
        mockMvc.finishInterview(session, id, answerMain = { answer })
        return id
    }

    private fun postingOf(interviewId: Long) = jdbc.queryForObject("SELECT job_posting_id FROM interviews WHERE id = ?", Long::class.java, interviewId)!!

    // ───────────── REQ-GRW-01 점수 추이 ─────────────

    @Test
    fun `REQ-GRW-01 REQ-GRW-02 면접 기록이 0회면 추이와 약한 역량이 비어 있다`() {
        val session = mockMvc.signupSession("user@example.com")

        val view = growth(session)

        view["sessions"].size() shouldBe 0
        view["competencyTrends"].size() shouldBe 0
        view["weakCompetencies"].size() shouldBe 0
        view["weakThreshold"].intValue() shouldBe 3
        view["window"].intValue() shouldBe 3
    }

    @Test
    fun `REQ-GRW-01 REQ-GRW-02 면접 기록이 1회면 1회차만 보이고 그 점수로 약한 역량을 고른다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id, answerMain = { it == 1 }) // 1번 4점, 2, 3번 건너뜀 1점

        val view = growth(session)

        view["sessions"].size() shouldBe 1
        view["sessions"][0]["round"].intValue() shouldBe 1
        view["sessions"][0]["interviewId"].longValue() shouldBe id
        items(view["weakCompetencies"]).map { it["competencyName"].stringValue() to it["average"].decimalValue().setScale(2).toPlainString() } shouldBe
            listOf("기술 깊이" to "1.00", "협업과 소통" to "1.00")
    }

    @Test
    fun `REQ-GRW-01 면접 기록이 3회면 회차별 총점과 역량별 점수 추이가 회차 순서로 나온다`() {
        val (session, _, first) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, first, answerMain = { false })
        val postingId = postingOf(first)
        interviewOnce(session, postingId, answer = true)
        interviewOnce(session, postingId, answer = true)

        val view = growth(session)

        items(view["sessions"]).map { it["round"].intValue() } shouldBe listOf(1, 2, 3)
        view["sessions"][0]["totalScore"].decimalValue().setScale(2).toPlainString() shouldBe "0.00"
        view["sessions"][0]["grade"].stringValue() shouldBe "D"
        val trends = items(view["competencyTrends"])
        trends.forEach { items(it["points"]).map { p -> p["round"].intValue() } shouldBe listOf(1, 2, 3) }
    }

    @Test
    fun `REQ-GRW-01 평가가 끝나지 않은 면접(진행 중, 포기)은 추이에 없다`() {
        val (session, _, first) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, first)
        val postingId = postingOf(first)
        val second = interviewOnce(session, postingId, answer = true)
        com.mockinterview.interview.InterviewSupport.run { mockMvc.abandon(session, mockMvc.startInterview(session, postingId, 3).json()["id"].longValue()) }
        mockMvc.startInterview(session, postingId, 3) // 진행 중

        items(growth(session)["sessions"]).map { it["interviewId"].longValue() } shouldBe listOf(first, second)
    }

    @Test
    fun `REQ-GRW-01 지운 면접 기록은 추이에서 빠지고 남은 면접이 1회차가 된다`() {
        val (session, _, first) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, first)
        val second = interviewOnce(session, postingOf(first), answer = true)

        mockMvc.delete("/api/interviews/$first") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        val sessions = items(growth(session)["sessions"])
        sessions.map { it["interviewId"].longValue() to it["round"].intValue() } shouldBe listOf(second to 1)
    }

    @Test
    fun `REQ-AUTH-03 REQ-GRW-01 다른 사용자의 면접은 내 추이에 없다`() {
        val (owner, _, id) = mockMvc.startedInterview("owner@example.com", questionCount = 3)
        mockMvc.finishInterview(owner, id)
        val other = mockMvc.signupSession("other@example.com")

        growth(other)["sessions"].size() shouldBe 0
    }

    // ───────────── REQ-GRW-02 약점 재출제 ─────────────

    @Test
    fun `REQ-GRW-02 지난 면접에서 약했던 역량을 다음 면접 질문에 WEAKNESS로 우선 넣는다`() {
        val (session, _, first) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, first, answerMain = { it == 1 }) // 협업과 소통, 기술 깊이가 1점
        fake.reset()

        val second = mockMvc.startInterview(session, postingOf(first), 3).json()["id"].longValue()

        val request = fake.receivedRequests().single { it.task == LlmTaskType.QUESTION_GENERATION }
        request.parameters["weakCompetencies"] shouldBe listOf("기술 깊이", "협업과 소통")
        jdbc.queryForList(
            "SELECT competency_name FROM questions WHERE interview_id = ? AND source = 'WEAKNESS' ORDER BY seq", String::class.java, second,
        ) shouldBe listOf("기술 깊이", "협업과 소통")
    }

    @Test
    fun `REQ-GRW-02 면접 기록이 없거나 약한 역량이 없으면 WEAKNESS 질문 없이 만든다`() {
        val (session, _, first) = mockMvc.startedInterview(questionCount = 3) // 기록 0회에서 시작
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ? AND source = 'WEAKNESS'", Int::class.java, first) shouldBe 0
        mockMvc.finishInterview(session, first) // 4, 3, 4점: 약한 역량 없음
        fake.reset()

        val second = mockMvc.startInterview(session, postingOf(first), 3).json()["id"].longValue()

        fake.receivedRequests().single { it.task == LlmTaskType.QUESTION_GENERATION }.parameters.containsKey("weakCompetencies") shouldBe false
        jdbc.queryForObject("SELECT COUNT(*) FROM questions WHERE interview_id = ? AND source = 'WEAKNESS'", Int::class.java, second) shouldBe 0
    }

    @Test
    fun `REQ-GRW-02 REQ-RES-04 이력서 배분을 먼저 채우고 남은 자리에만 약한 역량을 넣는다`() {
        val (session, _, interviewId) = mockMvc.startedInterview(questionCount = 3)
        val userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'user@example.com'", Long::class.java)!!
        val owner = CurrentUser(userId, "user@example.com", isAdmin = false, isDemo = false)
        val resume = ResumeQuestionContext("경력 요약", listOf("주문 서비스 캐시 도입"), gapCompetencies = listOf("주도성"))
        val weakest = listOf("문제 해결", "협업과 소통", "기술 깊이")
        fake.reset()

        // 5개: 경험 2, 부족 역량 1, 남은 2자리에 약한 역량 2개
        val five = questionSets.generateQuestionSet(owner, postingOf(interviewId), 5, resume, weakest)
        five.questions.groupBy { it.source }.mapValues { it.value.size } shouldBe mapOf("RESUME" to 2, "GAP" to 1, "WEAKNESS" to 2)
        five.questions.filter { it.source == "WEAKNESS" }.map { it.competencyName } shouldBe listOf("문제 해결", "협업과 소통")

        // 3개: 경험 2, 부족 역량 1, 남는 자리가 없어 약한 역량 없음
        val three = questionSets.generateQuestionSet(owner, postingOf(interviewId), 3, resume, weakest)
        three.questions.count { it.source == "WEAKNESS" } shouldBe 0
        fake.receivedRequests().filter { it.task == LlmTaskType.QUESTION_GENERATION } shouldHaveSize 2
        session.access.isNotEmpty() shouldBe true
    }
}
