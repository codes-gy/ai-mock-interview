package com.mockinterview.admin

import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.get
import tools.jackson.databind.JsonNode
import java.sql.Timestamp
import java.time.Instant

/**
 * 운영 대시보드 지표 (기획서 6.14절 REQ-ADM-01~04).
 * 테스트 시각 2026-12-05T00:00Z는 한국 시간 2026-12-05 09:00이므로 하루 단위 지표는 2026-12-05에 모인다.
 */
class AdminMetricsIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient

    @AfterEach
    fun resetFake() = fake.reset()

    private fun metrics(session: Session?, query: String = "?from=2026-12-05&to=2026-12-05"): MockHttpServletResponse =
        mockMvc.get("/api/admin/metrics$query") { session?.let { cookie(it.accessCookie) } }.andReturn().response

    private fun admin() = mockMvc.signupSession(AuthSupport.ADMIN_EMAIL)

    private fun names(node: JsonNode): Set<String> = node.propertyNames().asSequence().toSet()

    private fun insertLlmLog(model: String?, input: Int, output: Int, latency: Long, success: Boolean, at: Instant = DEFAULT_NOW) =
        jdbc.update(
            """
            INSERT INTO llm_call_logs (task, prompt_version, provider, model, input_tokens, output_tokens, latency_ms, success, error_type, created_at)
            VALUES ('ANSWER_SCORING', 'v1', 'real', ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            model, input, output, latency, success, if (success) null else "SERVER_ERROR", Timestamp.from(at),
        )

    // ───────────── REQ-ADM-04 접근 제어 ─────────────

    @Test
    fun `REQ-ADM-04 운영자가 아니면 403, 로그인하지 않았으면 401`() {
        val user = mockMvc.signupSession("user@example.com")

        metrics(user).status shouldBe 403
        metrics(user).json()["code"].stringValue() shouldBe "FORBIDDEN"
        metrics(null).status shouldBe 401
        metrics(admin()).status shouldBe 200
    }

    @Test
    fun `REQ-ADM-04 응답 필드가 고정되어 있고 이메일 같은 개인 식별 정보가 없다`() {
        val (session, _, id) = mockMvc.startedInterview("person@example.com", questionCount = 3)
        mockMvc.finishInterview(session, id)
        jdbc.update("INSERT INTO injection_events (user_id, source, pattern_id, created_at) SELECT id, 'answer', 'IGNORE_INSTRUCTIONS', ? FROM users", Timestamp.from(DEFAULT_NOW))

        val response = metrics(admin())

        val body = response.json()
        names(body) shouldBe setOf(
            "from", "to", "timeZone", "days", "totals", "llmByModel", "promptVersionScores", "injectionBySource", "purgeRuns",
            "pricing", "pricingSource", "pricingCheckedOn",
        )
        names(body["days"][0]) shouldBe setOf(
            "date", "signups", "interviewsStarted", "interviewsCompleted", "interviewsFailed", "llmCalls", "llmFailures",
            "llmErrorRatePercent", "inputTokens", "outputTokens", "estimatedCostUsd", "averageLatencyMs", "injectionDetections",
        )
        names(body["injectionBySource"][0]) shouldBe setOf("source", "count")
        response.contentAsString shouldNotContain "@example.com"
        response.contentAsString shouldNotContain "userId"
        response.contentAsString shouldNotContain "email"
    }

    // ───────────── REQ-ADM-01 사용량 ─────────────

    @Test
    fun `REQ-ADM-01 일별 가입자, 면접 시작, 완료, 실패 수를 한국 시간 날짜로 센다`() {
        val (session, postingId, done) = mockMvc.startedInterview("one@example.com", questionCount = 3)
        mockMvc.finishInterview(session, done)
        fake.useScenario(FakeLlmScenario.SERVER_ERROR)
        mockMvc.startInterview(session, postingId, 3) // 질문 생성 실패로 FAILED
        fake.reset()
        mockMvc.signupSession("two@example.com")
        val adminSession = admin()
        // 하루 전(한국 시간 12-04 23:59)에 가입한 사용자는 12-05에 세지 않는다
        jdbc.update("UPDATE users SET created_at = ? WHERE email = 'two@example.com'", Timestamp.from(Instant.parse("2026-12-04T14:59:59Z")))

        val body = metrics(adminSession).json()
        body["timeZone"].stringValue() shouldBe "Asia/Seoul"
        body["days"].size() shouldBe 1
        val d = body["days"][0]
        d["date"].stringValue() shouldBe "2026-12-05"
        d["signups"].longValue() shouldBe 2 // one, admin
        d["interviewsStarted"].longValue() shouldBe 2
        d["interviewsCompleted"].longValue() shouldBe 1
        d["interviewsFailed"].longValue() shouldBe 1
    }

    @Test
    fun `REQ-ADM-01 기간의 모든 날짜가 나오고 기록이 없는 날은 0이며 합계는 기간 전체다`() {
        val adminSession = admin()

        val body = metrics(adminSession, "?from=2026-12-03&to=2026-12-05").json()

        (0 until body["days"].size()).map { body["days"][it]["date"].stringValue() } shouldBe listOf("2026-12-03", "2026-12-04", "2026-12-05")
        body["days"][0]["signups"].longValue() shouldBe 0
        body["days"][2]["signups"].longValue() shouldBe 1
        body["totals"]["signups"].longValue() shouldBe 1
    }

    @Test
    fun `REQ-ADM-01 기간이 거꾸로이거나 92일을 넘으면 400`() {
        val adminSession = admin()

        metrics(adminSession, "?from=2026-12-06&to=2026-12-05").status shouldBe 400
        metrics(adminSession, "?from=2026-09-01&to=2026-12-05").status shouldBe 400
        metrics(adminSession, "").json()["days"].size() shouldBe 7
    }

    // ───────────── REQ-ADM-02 LLM 지표 ─────────────

    @Test
    fun `REQ-ADM-02 일별 LLM 호출 수, 토큰, 추정 비용, 오류율, 평균 지연`() {
        val adminSession = admin()
        insertLlmLog("claude-opus-5-5", 50_000, 15_000, 1_000, success = true) // 0.2 + 0.3 = 0.5달러
        insertLlmLog("claude-opus-5-5", 10_000, 0, 2_000, success = false) // 0.04달러
        insertLlmLog("fake", 1_000_000, 1_000_000, 3, success = true) // 단가 없음, 0원
        insertLlmLog("claude-opus-5-5", 1, 1, 1, success = true, at = Instant.parse("2026-12-05T15:00:00Z")) // 한국 시간 12-06, 범위 밖

        val body = metrics(adminSession).json()

        val d = body["days"][0]
        d["llmCalls"].longValue() shouldBe 3
        d["llmFailures"].longValue() shouldBe 1
        d["llmErrorRatePercent"].decimalValue().setScale(2).toPlainString() shouldBe "33.33"
        d["inputTokens"].longValue() shouldBe 1_060_000
        d["outputTokens"].longValue() shouldBe 1_015_000
        d["estimatedCostUsd"].decimalValue().setScale(6).toPlainString() shouldBe "0.540000"
        d["averageLatencyMs"].decimalValue().setScale(1).toPlainString() shouldBe "1001.0"
        val byModel = (0 until body["llmByModel"].size()).associate { body["llmByModel"][it]["model"].stringValue() to body["llmByModel"][it] }
        byModel.getValue("claude-opus-5-5")["calls"].longValue() shouldBe 2
        byModel.getValue("fake")["priced"].booleanValue() shouldBe false
        body["pricingSource"].stringValue() shouldBe "https://platform.claude.com/docs/en/about-claude/pricing"
        body["pricingCheckedOn"].stringValue() shouldBe "2026-12-04"
        val opus = (0 until body["pricing"].size()).map { body["pricing"][it] }.single { it["model"].stringValue() == "claude-opus-5-5" }
        opus["inputPerMillionUsd"].decimalValue().setScale(2).toPlainString() shouldBe "4.00"
        opus["outputPerMillionUsd"].decimalValue().setScale(2).toPlainString() shouldBe "20.00"
    }

    @Test
    fun `REQ-ADM-02 프롬프트 버전별 평균 점수 - LLM을 부르지 않은 평가는 none으로 따로 묶는다`() {
        val (s1, _, i1) = mockMvc.startedInterview("one@example.com", questionCount = 3)
        mockMvc.finishInterview(s1, i1) // 67.65점, 현재 채점 프롬프트 버전
        val (s2, _, i2) = mockMvc.startedInterview("two@example.com", questionCount = 3)
        mockMvc.finishInterview(s2, i2, answerMain = { false }) // 모두 건너뜀, 0점, LLM 미사용

        val scores = metrics(admin()).json()["promptVersionScores"]

        val rows = (0 until scores.size()).map { scores[it] }
        rows.map { Triple(it["promptVersion"].stringValue(), it["evaluations"].longValue(), it["averageTotalScore"].decimalValue().setScale(2).toPlainString()) } shouldBe
            listOf(Triple(AnswerScoringTask.promptVersion, 1L, "67.65"), Triple("none", 1L, "0.00"))
    }

    // ───────────── REQ-ADM-03 보안 지표 ─────────────

    @Test
    fun `REQ-ADM-03 인젝션 탐지 건수(일별, 출처별)와 파기 작업 실행 결과`() {
        val adminSession = admin()
        listOf("answer", "answer", "job_posting").forEach {
            jdbc.update("INSERT INTO injection_events (source, pattern_id, created_at) VALUES (?, 'IGNORE_INSTRUCTIONS', ?)", it, Timestamp.from(DEFAULT_NOW))
        }
        jdbc.update(
            "INSERT INTO purge_runs (trigger, started_at, finished_at, target_count, deleted_count) VALUES ('SCHEDULED', ?, ?, 3, 3)",
            Timestamp.from(DEFAULT_NOW), Timestamp.from(DEFAULT_NOW.plusSeconds(2)),
        )

        val body = metrics(adminSession).json()

        body["days"][0]["injectionDetections"].longValue() shouldBe 3
        body["injectionBySource"][0]["source"].stringValue() shouldBe "answer"
        body["injectionBySource"][0]["count"].longValue() shouldBe 2
        val run = body["purgeRuns"][0]
        run["trigger"].stringValue() shouldBe "SCHEDULED"
        run["targetCount"].intValue() shouldBe 3
        run["deletedCount"].intValue() shouldBe 3
    }
}
