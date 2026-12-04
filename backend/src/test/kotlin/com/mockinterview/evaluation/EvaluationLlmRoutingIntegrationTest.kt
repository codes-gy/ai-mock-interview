package com.mockinterview.evaluation

import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.evaluation.EvaluationSupport.reportJson
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.jobposting.JobPostingLlmRoutingIntegrationTest
import com.mockinterview.jobposting.JobPostingLlmRoutingIntegrationTest.ProgrammableLlmClient
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.post

/**
 * 게이트웨이 뒤의 클라이언트를 테스트용으로 바꿔, 가짜 LLM 시나리오로 만들 수 없는 채점 출력(문자열 점수, 소수 점수, 개인정보가 든 피드백)과
 * 데모 계정의 가짜 LLM 강제를 검증한다. 일반 사용자는 real 쪽, 데모 사용자는 fake 쪽으로 간다.
 *
 * 면접은 1번 질문만 답하고(꼬리 질문은 건너뜀) 나머지를 건너뛰므로 채점 요청에는 질문 하나가 들어간다.
 */
@Import(JobPostingLlmRoutingIntegrationTest.Config::class)
class EvaluationLlmRoutingIntegrationTest : IntegrationTest() {

    @Autowired @Qualifier("fakeSide") lateinit var fakeSide: ProgrammableLlmClient
    @Autowired @Qualifier("realSide") lateinit var realSide: ProgrammableLlmClient

    @BeforeEach
    fun resetClients() {
        fakeSide.reset()
        realSide.reset()
    }

    private val followUp = """{"question":"그때 본인이 맡은 역할은 무엇이었나요?"}"""

    private fun scoring(score: String, feedback: String = "결과를 수치로 말하면 좋습니다.", strengths: String = "\"구조적으로 설명함\"") =
        """{"scores":[{"questionNumber":1,"score":$score,"rationale":"캐시 도입으로 응답 시간을 줄인 사실을 말했습니다.",""" +
            """"feedback":"$feedback","improvedAnswer":"문제, 원인, 해결, 결과 순서로 답합니다."}],"strengths":[$strengths],"weaknesses":["수치가 부족함"]}"""

    private fun scoringRequests(client: ProgrammableLlmClient) = client.requests.filter { it.task == LlmTaskType.ANSWER_SCORING }

    /** 면접을 시작해 1번만 답하고 끝낸다. 채점은 [client]로 간다 */
    private fun interviewScoredBy(session: Session, client: ProgrammableLlmClient): Long {
        client.reply(LlmTaskType.FOLLOW_UP_QUESTION, followUp)
        val postingId = mockMvc.registerPosting(session).postingId()
        val id = mockMvc.startInterview(session, postingId).json()["id"].longValue()
        mockMvc.finishInterview(session, id, answerMain = { it == 1 }, followUpAnswer = "")
        return id
    }

    private fun evaluationStatus(id: Long) = jdbc.queryForObject("SELECT status FROM evaluations WHERE interview_id = ?", String::class.java, id)

    // ───────────── REQ-EVAL-01 점수 형식 ─────────────

    @ParameterizedTest(name = "점수 {0} 거부 후 재요청")
    @ValueSource(strings = ["0", "6", "3.5", "\"4점\"", "\"4\"", "null"])
    fun `REQ-EVAL-01 범위 밖이나 정수가 아닌 점수는 게이트웨이 출력 스키마가 거부하고 재요청해 올바른 점수만 저장한다`(bad: String) {
        val session = mockMvc.signupSession("user@example.com")
        realSide.reply(LlmTaskType.ANSWER_SCORING, scoring(bad), scoring("2"))

        val id = interviewScoredBy(session, realSide)

        scoringRequests(realSide) shouldHaveSize 2
        evaluationStatus(id) shouldBe "EVALUATED"
        jdbc.queryForObject("SELECT score FROM evaluation_questions WHERE seq = 1", Int::class.java) shouldBe 2
    }

    @Test
    fun `REQ-EVAL-01 REQ-EVAL-05 문자열 점수 4점이 재요청에서도 오면 받아들이지 않고 EVAL_FAILED`() {
        val session = mockMvc.signupSession("user@example.com")
        realSide.reply(LlmTaskType.ANSWER_SCORING, scoring("\"4점\""), scoring("\"4점\""))

        val id = interviewScoredBy(session, realSide)

        scoringRequests(realSide) shouldHaveSize 2 // 처음 요청과 재요청 1회
        evaluationStatus(id) shouldBe "EVAL_FAILED"
        jdbc.queryForObject("SELECT COUNT(*) FROM evaluation_questions", Int::class.java) shouldBe 0
        jdbc.queryForObject("SELECT total_score FROM evaluations WHERE interview_id = ?", java.math.BigDecimal::class.java, id) shouldBe null
    }

    // ───────────── REQ-PII-07 ─────────────

    @Test
    fun `REQ-PII-07 REQ-EVAL-04 LLM이 준 피드백과 강점에 개인정보가 있어도 리포트에는 마스킹본만 저장한다`() {
        val session = mockMvc.signupSession("user@example.com")
        realSide.reply(
            LlmTaskType.ANSWER_SCORING,
            scoring("3", feedback = "궁금하면 010-1234-5678로 연락하세요.", strengths = "\"메일 test-user@example.com 공유\""),
        )

        val id = interviewScoredBy(session, realSide)

        val feedback = jdbc.queryForObject("SELECT feedback FROM evaluation_questions WHERE seq = 1", String::class.java)!!
        feedback shouldNotContain "010-1234-5678"
        feedback shouldContain "연락하세요"
        val strength = jdbc.queryForObject("SELECT text FROM evaluation_strengths", String::class.java)!!
        strength shouldNotContain "test-user@example.com"
        mockMvc.reportJson(session, id)["questions"][0]["feedback"].stringValue() shouldNotContain "010-1234-5678"
    }

    // ───────────── REQ-AUTH-05 ─────────────

    @Test
    fun `REQ-AUTH-05 REQ-EVAL-01 데모 사용자의 채점은 LLM_PROVIDER가 real이어도 가짜 LLM으로 호출한다`() {
        val demo = mockMvc.post("/api/auth/demo").andReturn().response.session()
        fakeSide.reply(LlmTaskType.ANSWER_SCORING, scoring("4"))

        val id = interviewScoredBy(demo, fakeSide)

        scoringRequests(fakeSide) shouldHaveSize 1
        scoringRequests(realSide) shouldHaveSize 0
        evaluationStatus(id) shouldBe "EVALUATED"
    }

    @Test
    fun `REQ-AUTH-05 REQ-EVAL-05 데모 사용자의 재평가도 가짜 LLM으로 호출한다`() {
        val demo = mockMvc.post("/api/auth/demo").andReturn().response.session()
        fakeSide.reply(LlmTaskType.ANSWER_SCORING, scoring("9"), scoring("9"), scoring("4"))
        val id = interviewScoredBy(demo, fakeSide)
        evaluationStatus(id) shouldBe "EVAL_FAILED"

        mockMvc.post("/api/interviews/$id/report/retry") { cookie(demo.accessCookie) }.andReturn().response.status shouldBe 202

        evaluationStatus(id) shouldBe "EVALUATED"
        scoringRequests(realSide) shouldHaveSize 0
    }
}
