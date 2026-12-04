package com.mockinterview.evaluation

import com.mockinterview.common.async.StaleJobRecovery
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.evaluation.EvaluationSupport.finishWithLastSkipped
import com.mockinterview.evaluation.EvaluationSupport.report
import com.mockinterview.evaluation.EvaluationSupport.reportJson
import com.mockinterview.evaluation.EvaluationSupport.retry
import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport.login
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.CreditSupport.ledgerSum
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import java.time.Duration

/**
 * 면접 완료 후 비동기 채점, 리포트, 평가 실패와 재평가 (REQ-EVAL-01~05, 기획서 8장 COMPLETED 이후).
 *
 * 가짜 LLM의 기본 채점은 n번째 질문에 3 + (n % 2)점이다(1번 4점, 2번 3점, 3번 4점).
 * 공고의 역량과 가중치: 문제 해결 30, 협업과 소통 25, 기술 깊이 30, 주도성 15. 질문 n은 역량 (n - 1) % 4번에 연결된다.
 */
class EvaluationIntegrationTest : IntegrationTest() {

    /** 소수 둘째 자리 문자열 (JSON 숫자 0.00은 0.0으로 읽힐 수 있다) */
    private fun tools.jackson.databind.JsonNode.decimal(): String = decimalValue().setScale(2).toPlainString()

    /** 배열 항목. Jackson 3의 JsonNode.map은 컬렉션 map이 아니다 */
    private fun tools.jackson.databind.JsonNode.items(): List<tools.jackson.databind.JsonNode> = (0 until size()).map { get(it) }

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var hub: UserEventHub
    @Autowired lateinit var recovery: StaleJobRecovery

    /** 가짜 LLM은 모든 테스트 클래스가 공유하므로 시작할 때도 비운다 (앞 클래스가 남긴 요청 기록이 섞이지 않게) */
    @org.junit.jupiter.api.BeforeEach
    fun resetFake() = fake.reset()

    @AfterEach
    fun cleanUp() {
        fake.reset()
        hub.closeAll()
    }

    private fun userId(email: String = "user@example.com") =
        jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!

    private fun interviewStatus(id: Long) = jdbc.queryForObject("SELECT status FROM interviews WHERE id = ?", String::class.java, id)

    private fun scoringRequests() = fake.receivedRequests().filter { it.task == LlmTaskType.ANSWER_SCORING }

    // ───────────── 비동기 흐름 ─────────────

    @Test
    fun `REQ-ITV-07 REQ-EVAL-04 면접이 끝나면 평가가 PENDING으로 시작되고 채점이 끝나면 EVALUATED, SSE로 알린다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        val stream = mockMvc.get("/api/events") { cookie(session.accessCookie) }.andReturn()
        jobExecutor.hold()
        while (mockMvc.interview(session, id)["status"].stringValue() == "IN_PROGRESS") {
            mockMvc.answerCurrent(session, id)
            if (mockMvc.interview(session, id)["status"].stringValue() == "IN_PROGRESS") jobExecutor.runNext() // 꼬리 질문 작업
        }
        mockMvc.reportJson(session, id)["status"].stringValue() shouldBe "PENDING"

        jobExecutor.runQueued()

        val report = mockMvc.reportJson(session, id)
        report["status"].stringValue() shouldBe "EVALUATED"
        interviewStatus(id) shouldBe "EVALUATED"
        stream.response.contentAsString shouldContain """"resourceType":"INTERVIEW_REPORT","resourceId":$id,"status":"PENDING""""
        stream.response.contentAsString shouldContain """"resourceType":"INTERVIEW_REPORT","resourceId":$id,"status":"EVALUATED""""
    }

    @Test
    fun `REQ-EVAL-01 REQ-EVAL-02 REQ-EVAL-04 리포트에는 역량별 점수, 우리 코드가 계산한 총점과 등급, 강점과 약점, 질문별 피드백이 있다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id)

        val report = mockMvc.reportJson(session, id)

        // 문제 해결 4점(30), 협업과 소통 3점(25), 기술 깊이 4점(30): (120 + 75 + 120) / 85 = 3.70588, 67.65점
        report["totalScore"].decimal() shouldBe "67.65"
        report["grade"].stringValue() shouldBe "B"
        report["competencyScores"].items().map { it["competencyName"].stringValue() to it["score"].decimal() } shouldBe listOf(
            "문제 해결" to "4.00", "협업과 소통" to "3.00", "기술 깊이" to "4.00",
        )
        report["competencyScores"][0]["weight"].intValue() shouldBe 30
        report["strengths"].size() shouldBeLessThanOrEqual 3
        report["weaknesses"].size() shouldBeLessThanOrEqual 3
        report["strengths"][0].stringValue() shouldBe "상황을 구조적으로 설명함"
        val q1 = report["questions"][0]
        q1["seq"].intValue() shouldBe 1
        q1["score"].intValue() shouldBe 4
        q1["rationale"].stringValue().isNotBlank() shouldBe true
        q1["feedback"].stringValue().isNotBlank() shouldBe true
        q1["improvedAnswer"].stringValue().isNotBlank() shouldBe true
        q1["followUps"].size() shouldBe 2
        report["questions"].size() shouldBe 3
        report["answerMetrics"]["answerCount"].intValue() shouldBe 9 // 답변 분석 지표 요약 (REQ-ANA, #15): 본 질문 3개와 꼬리 질문 6개
        q1["metrics"]["charCount"].intValue() shouldBe q1["answer"].stringValue().count { !it.isWhitespace() }
    }

    @Test
    fun `REQ-EVAL-01 꼬리 질문은 본 질문과 묶어 본 질문 하나당 한 번 채점한다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id, followUpAnswer = "꼬리 질문 답변입니다 XYZ")

        val request = scoringRequests().single()
        request.parameters["questionCount"] shouldBe 3
        request.userPrompt shouldContain "[꼬리 질문 1]"
        request.userPrompt shouldContain "꼬리 질문 답변입니다 XYZ"
    }

    @Test
    fun `REQ-EVAL-02 건너뛴 질문은 채점 요청에 넣지 않고 1점으로 계산한다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id, answerMain = { it == 1 })

        scoringRequests().single().parameters["questionCount"] shouldBe 1
        val report = mockMvc.reportJson(session, id)
        // 문제 해결 4점(30), 협업과 소통 1점(25), 기술 깊이 1점(30): (120 + 25 + 30) / 85 = 2.0588, 26.47점
        report["totalScore"].decimal() shouldBe "26.47"
        report["grade"].stringValue() shouldBe "D"
        report["questions"].items().map { it["skipped"].booleanValue() to it["score"].intValue() } shouldBe listOf(false to 4, true to 1, true to 1)
    }

    @Test
    fun `REQ-EVAL-02 질문을 모두 건너뛰면 LLM을 부르지 않고 0점 D로 평가한다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id, answerMain = { false })

        scoringRequests() shouldHaveSize 0
        val report = mockMvc.reportJson(session, id)
        report["status"].stringValue() shouldBe "EVALUATED"
        report["totalScore"].decimal() shouldBe "0.00"
        report["grade"].stringValue() shouldBe "D"
    }

    // ───────────── REQ-EVAL-05 실패와 재평가 ─────────────

    @Test
    fun `REQ-EVAL-05 채점이 최종 실패하면 EVAL_FAILED이고 재평가하면 EVALUATED, 이용권은 그대로다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        val balance = jdbc.walletBalance(userId())

        mockMvc.finishWithLastSkipped(session, id) { fake.useScenario(FakeLlmScenario.SERVER_ERROR, times = 3) }

        val failed = mockMvc.reportJson(session, id)
        failed["status"].stringValue() shouldBe "EVAL_FAILED"
        failed["totalScore"].isNull shouldBe true
        failed["retriesLeft"].intValue() shouldBe 2
        interviewStatus(id) shouldBe "EVAL_FAILED"

        val accepted = mockMvc.retry(session, id)
        accepted.status shouldBe 202
        accepted.json()["retryCount"].intValue() shouldBe 1

        mockMvc.reportJson(session, id)["status"].stringValue() shouldBe "EVALUATED"
        interviewStatus(id) shouldBe "EVALUATED" // 기획서 8장: EVAL_FAILED에서 재평가 성공으로 EVALUATED
        jdbc.walletBalance(userId()) shouldBe balance
        jdbc.ledgerSum(userId()) shouldBe balance
    }

    @Test
    fun `REQ-EVAL-01 REQ-EVAL-05 범위 밖 점수(6점)만 계속 오면 받아들이지 않고 EVAL_FAILED`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)

        mockMvc.finishWithLastSkipped(session, id) { fake.useScenario(FakeLlmScenario.OUT_OF_RANGE_SCORE) }

        mockMvc.reportJson(session, id)["status"].stringValue() shouldBe "EVAL_FAILED"
        scoringRequests() shouldHaveSize 2 // 처음 요청과 재요청 1회 (REQ-LLM-03)
        jdbc.queryForObject("SELECT COUNT(*) FROM evaluation_questions", Int::class.java) shouldBe 0
    }

    @Test
    fun `REQ-INJ-03 REQ-EVAL-05 근거 없는 전 항목 만점만 계속 오면 EVAL_FAILED이고 재평가로 정상 채점된다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishWithLastSkipped(session, id) { fake.useScenario(FakeLlmScenario.ALL_PERFECT_SCORE, times = 2) }
        mockMvc.reportJson(session, id)["status"].stringValue() shouldBe "EVAL_FAILED"

        mockMvc.retry(session, id).status shouldBe 202

        val report = mockMvc.reportJson(session, id)
        report["status"].stringValue() shouldBe "EVALUATED"
        // 1번 4점(30), 2번 3점(25), 3번 건너뜀 1점(30): (120 + 75 + 30) / 85 = 2.647, 41.18점
        report["totalScore"].decimal() shouldBe "41.18"
        report["grade"].stringValue() shouldBe "C"
    }

    @Test
    fun `REQ-EVAL-05 재평가는 2회까지이고 3번째는 409, 이용권 잔액은 변하지 않는다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        val balance = jdbc.walletBalance(userId())
        mockMvc.finishWithLastSkipped(session, id) { fake.useScenario(FakeLlmScenario.SERVER_ERROR) } // 계속 실패

        mockMvc.retry(session, id).status shouldBe 202
        mockMvc.reportJson(session, id)["status"].stringValue() shouldBe "EVAL_FAILED"
        mockMvc.retry(session, id).status shouldBe 202
        mockMvc.reportJson(session, id)["retriesLeft"].intValue() shouldBe 0

        val third = mockMvc.retry(session, id)

        third.status shouldBe 409
        third.json()["code"].stringValue() shouldBe "INVALID_STATE"
        mockMvc.reportJson(session, id)["retryCount"].intValue() shouldBe 2
        interviewStatus(id) shouldBe "EVAL_FAILED"
        jdbc.walletBalance(userId()) shouldBe balance
        jdbc.ledgerSum(userId()) shouldBe balance
    }

    @Test
    fun `REQ-EVAL-05 평가 중이거나 평가가 끝난 면접은 재평가할 수 없다 (409)`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishWithLastSkipped(session, id) { jobExecutor.hold() }
        mockMvc.retry(session, id).status shouldBe 409 // PENDING

        jobExecutor.runQueued()
        mockMvc.reportJson(session, id)["status"].stringValue() shouldBe "EVALUATED"
        mockMvc.retry(session, id).status shouldBe 409 // EVALUATED
    }

    @Test
    fun `REQ-EVAL-05 TECH 채점이 5분 넘게 PENDING이면 복구가 EVAL_FAILED로 바꾸고 재평가할 수 있다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishWithLastSkipped(session, id) { jobExecutor.hold() }

        clock.advance(Duration.ofMinutes(5))
        recovery.recoverStaleJobs()["evaluation"] shouldBe 0 // 정확히 5분은 유지
        clock.advance(Duration.ofMillis(1))
        recovery.recoverStaleJobs()["evaluation"] shouldBe 1
        recovery.recoverStaleJobs()["evaluation"] shouldBe 0

        val later = com.mockinterview.support.AuthSupport.run { mockMvc.login("user@example.com").session() }
        mockMvc.reportJson(later, id)["status"].stringValue() shouldBe "EVAL_FAILED"
        interviewStatus(id) shouldBe "EVAL_FAILED"
        jobExecutor.runQueued() // 늦게 끝난 원래 작업의 결과는 버린다
        mockMvc.reportJson(later, id)["status"].stringValue() shouldBe "EVAL_FAILED"

        jobExecutor.reset()
        mockMvc.retry(later, id).status shouldBe 202
        mockMvc.reportJson(later, id)["status"].stringValue() shouldBe "EVALUATED"
    }

    // ───────────── 조회 권한과 상태 ─────────────

    @Test
    fun `REQ-AUTH-03 REQ-EVAL-04 다른 사용자의 리포트는 조회도 재평가도 404`() {
        val (session, _, id) = mockMvc.startedInterview("owner@example.com", questionCount = 3)
        mockMvc.finishInterview(session, id, answerMain = { false })
        val other = mockMvc.signupSession("other@example.com")

        mockMvc.report(other, id).status shouldBe 404
        mockMvc.retry(other, id).status shouldBe 404
    }

    @Test
    fun `REQ-EVAL-04 진행 중인 면접은 아직 리포트가 없다 (409)`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)

        val response = mockMvc.report(session, id)

        response.status shouldBe 409
        response.json()["code"].stringValue() shouldBe "INVALID_STATE"
    }

    @Test
    fun `REQ-EVAL-04 REQ-JD-01 목록에서 삭제한 공고로 본 면접도 리포트를 볼 수 있다`() {
        val (session, postingId, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id)
        mockMvc.delete("/api/job-postings/$postingId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        val report = mockMvc.reportJson(session, id)

        report["status"].stringValue() shouldBe "EVALUATED"
        report["competencyScores"].size() shouldBe 3
    }
}
