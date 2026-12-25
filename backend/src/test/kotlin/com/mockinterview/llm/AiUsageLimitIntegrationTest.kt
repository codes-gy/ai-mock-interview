package com.mockinterview.llm

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.application.AiUsageLimiter
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.resume.infra.TestPdfs
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.demoSession
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import java.sql.Timestamp
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * REQ-LLM-08 AI 사용량 상한. 기준 시각 DEFAULT_NOW는 2026-12-05T00:00Z = 한국 시간 09시.
 * 설정값: 사용자당 하루 분석 20회, 서비스 전체 하루 추정 비용 5달러. 단가는 claude-opus-5-5 입력 4달러, 출력 20달러(백만 토큰당).
 */
class AiUsageLimitIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var limiter: AiUsageLimiter

    @AfterEach
    fun resetFake() = fake.reset()

    private fun userId(email: String) = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!

    private fun count(sql: String) = jdbc.queryForObject(sql, Long::class.java)!!

    /** 오늘 분석을 [n]번 한 상태로 만든다 */
    private fun useAnalyses(email: String, n: Int) {
        val user = CurrentUser(userId(email), email, isAdmin = false, isDemo = false)
        repeat(n) { limiter.consumeAnalysis(user) }
    }

    private fun seedCalls(
        inputTokens: Int,
        outputTokens: Int,
        model: String? = "claude-opus-5-5",
        provider: String = "claude",
        at: Instant = DEFAULT_NOW,
    ) = jdbc.update(
        """
        INSERT INTO llm_call_logs (task, prompt_version, provider, model, input_tokens, output_tokens, latency_ms, success, created_at)
        VALUES ('ANSWER_SCORING', 'v1', ?, ?, ?, ?, 10, TRUE, ?)
        """.trimIndent(),
        provider, model, inputTokens, outputTokens, Timestamp.from(at),
    )

    private fun uploadResume(session: Session): MockHttpServletResponse = mockMvc.multipart("/api/resumes") {
        cookie(session.accessCookie)
        file(MockMultipartFile("file", "resume.pdf", "application/pdf", TestPdfs.korean("경력: 결제 시스템 개편으로 주문 결제 API 응답 시간을 40% 줄였습니다. 사내 메신저 알림 서버를 설계했습니다.")))
    }.andReturn().response

    private fun analyzeGap(session: Session, resumeId: Long, postingId: Long): MockHttpServletResponse =
        mockMvc.post("/api/resumes/$resumeId/gap-analyses") {
            cookie(session.accessCookie)
            contentType = MediaType.APPLICATION_JSON
            content = """{"jobPostingId":$postingId}"""
        }.andReturn().response

    private fun MockHttpServletResponse.shouldBeRateLimited(messagePart: String) {
        status shouldBe 429
        json()["code"].stringValue() shouldBe "RATE_LIMITED"
        json()["detail"].stringValue() shouldContain messagePart
    }

    // 사용자별 하루 분석 횟수

    @Test
    fun `REQ-LLM-08 경계 하루 20번째 분석은 되고 21번째는 429이며 공고를 저장하지 않는다`() {
        val session = mockMvc.signupSession("user@example.com")
        useAnalyses("user@example.com", 19)

        mockMvc.registerPosting(session).status shouldBe 202
        mockMvc.registerPosting(session).shouldBeRateLimited("하루 20회")

        count("SELECT COUNT(*) FROM job_postings") shouldBe 1
    }

    @Test
    fun `REQ-LLM-08 공고, 이력서, 부족 역량 분석을 합쳐서 센다`() {
        val session = mockMvc.signupSession("user@example.com")
        useAnalyses("user@example.com", 17)
        val postingId = mockMvc.registerPosting(session).postingId() // 18
        val resumeId = uploadResume(session).json()["id"].longValue() // 19
        analyzeGap(session, resumeId, postingId).status shouldBe 202 // 20

        uploadResume(session).shouldBeRateLimited("하루 20회")
        count("SELECT COUNT(*) FROM resumes") shouldBe 1
    }

    @Test
    fun `REQ-LLM-08 이미 끝난 부족 역량 분석을 다시 요청하면 AI를 부르지 않으므로 세지 않는다`() {
        val session = mockMvc.signupSession("user@example.com")
        val postingId = mockMvc.registerPosting(session).postingId()
        val resumeId = uploadResume(session).json()["id"].longValue()
        analyzeGap(session, resumeId, postingId).status shouldBe 202
        useAnalyses("user@example.com", 17)

        analyzeGap(session, resumeId, postingId).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-08 실패한 분석을 다시 돌리는 것도 센다`() {
        val session = mockMvc.signupSession("user@example.com")
        fake.useScenario(FakeLlmScenario.SERVER_ERROR)
        val postingId = mockMvc.registerPosting(session).postingId()
        useAnalyses("user@example.com", 19)

        mockMvc.post("/api/job-postings/$postingId/analysis") { cookie(session.accessCookie) }.andReturn().response.shouldBeRateLimited("하루 20회")
        jdbc.queryForObject("SELECT analysis_status FROM job_postings WHERE id = ?", String::class.java, postingId) shouldBe "FAILED"
    }

    @Test
    fun `REQ-LLM-08 공고를 지우거나 내 데이터를 모두 지워도 횟수는 줄지 않는다`() {
        val session = mockMvc.signupSession("user@example.com")
        useAnalyses("user@example.com", 19)
        val postingId = mockMvc.registerPosting(session).postingId()
        mockMvc.delete("/api/job-postings/$postingId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204
        mockMvc.delete("/api/me/data") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        mockMvc.registerPosting(session).shouldBeRateLimited("하루 20회")
    }

    @Test
    fun `REQ-LLM-08 입력이 잘못된 요청은 세지 않는다`() {
        val session = mockMvc.signupSession("user@example.com")
        useAnalyses("user@example.com", 19)
        mockMvc.registerPosting(session, rawText = "짧음").status shouldBe 400

        mockMvc.registerPosting(session).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-08 경계 한국 시간 자정이 지나면 다시 센다`() {
        mockMvc.signupSession("user@example.com")
        clock.setTo(Instant.parse("2026-12-05T14:59:59Z")) // 한국 시간 23시 59분 59초
        useAnalyses("user@example.com", 20)
        val user = CurrentUser(userId("user@example.com"), "user@example.com", isAdmin = false, isDemo = false)
        shouldThrow<BusinessException> { limiter.consumeAnalysis(user) }.code shouldBe ErrorCode.RATE_LIMITED

        clock.setTo(Instant.parse("2026-12-05T15:00:00Z")) // 한국 시간 다음 날 0시
        limiter.consumeAnalysis(user)
        jdbc.queryForList("SELECT used FROM daily_analysis_usage ORDER BY used", Int::class.java) shouldBe listOf(1, 20)
    }

    @Test
    fun `REQ-LLM-08 다른 사용자의 횟수에는 영향을 주지 않는다`() {
        mockMvc.signupSession("heavy@example.com")
        useAnalyses("heavy@example.com", 20)

        mockMvc.registerPosting(mockMvc.signupSession("other@example.com")).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-08 동시에 40번 요청해도 20번만 통과한다`() {
        mockMvc.signupSession("user@example.com")
        val user = CurrentUser(userId("user@example.com"), "user@example.com", isAdmin = false, isDemo = false)
        val pool = Executors.newFixedThreadPool(8)
        val errors = try {
            pool.invokeAll((1..40).map { Callable { runCatching { limiter.consumeAnalysis(user) }.exceptionOrNull() } }).map { it.get() }
        } finally {
            pool.shutdown()
        }

        errors.count { it == null } shouldBe 20
        errors.filterNotNull().forEach { (it as? BusinessException)?.code shouldBe ErrorCode.RATE_LIMITED }
    }

    // 서비스 전체 하루 비용

    @Test
    fun `REQ-LLM-08 경계 추정 비용이 5달러 바로 아래면 되고 5달러에 닿으면 새 분석과 면접 시작이 429다`() {
        val session = mockMvc.signupSession("user@example.com")
        seedCalls(inputTokens = 0, outputTokens = 249_999) // 4.99998달러
        val postingId = mockMvc.registerPosting(session).postingId()

        seedCalls(inputTokens = 5, outputTokens = 0) // 합계 5달러
        mockMvc.registerPosting(session).shouldBeRateLimited("AI 사용량")
        uploadResume(session).shouldBeRateLimited("AI 사용량")
        mockMvc.startInterview(session, postingId).shouldBeRateLimited("AI 사용량")
        count("SELECT COUNT(*) FROM interviews") shouldBe 0
        count("SELECT balance FROM credit_wallets") shouldBe 3 // 이용권도 쓰지 않는다
    }

    @Test
    fun `REQ-LLM-08 비용 상한에 닿아도 진행 중인 면접은 계속된다`() {
        val started = mockMvc.startedInterview()
        seedCalls(inputTokens = 0, outputTokens = 1_000_000)

        mockMvc.answerCurrent(started.session, started.interviewId)
    }

    @Test
    fun `REQ-LLM-08 경계 어제 쓴 비용은 세지 않는다 (한국 시간 기준)`() {
        val session = mockMvc.signupSession("user@example.com")
        seedCalls(inputTokens = 0, outputTokens = 1_000_000, at = Instant.parse("2026-12-04T14:59:59Z")) // 한국 시간 전날 23시 59분 59초
        mockMvc.registerPosting(session).status shouldBe 202

        seedCalls(inputTokens = 0, outputTokens = 1_000_000, at = Instant.parse("2026-12-04T15:00:00Z")) // 오늘 0시
        mockMvc.registerPosting(session).shouldBeRateLimited("AI 사용량")
    }

    @Test
    fun `REQ-LLM-08 단가를 모르는 실제 모델은 가장 비싼 단가로 센다`() {
        val session = mockMvc.signupSession("user@example.com")
        seedCalls(inputTokens = 0, outputTokens = 125_000, model = "claude-unknown") // 2.5달러
        seedCalls(inputTokens = 0, outputTokens = 125_000, model = null) // 2.5달러

        mockMvc.registerPosting(session).shouldBeRateLimited("AI 사용량")
    }

    @Test
    fun `REQ-LLM-08 가짜 LLM 호출은 비용으로 세지 않는다`() {
        seedCalls(inputTokens = 100_000_000, outputTokens = 100_000_000, model = "fake", provider = "fake")

        mockMvc.registerPosting(mockMvc.signupSession("user@example.com")).status shouldBe 202
    }

    @Test
    fun `REQ-LLM-08 REQ-AUTH-05 공용 데모 계정은 가짜 LLM만 쓰므로 두 상한을 받지 않는다`() {
        val session = mockMvc.demoSession()
        seedCalls(inputTokens = 0, outputTokens = 1_000_000)
        val postingId = (1..21).map { mockMvc.registerPosting(session).also { it.status shouldBe 202 }.postingId() }.last()

        mockMvc.startInterview(session, postingId).status shouldBe 202
    }
}
