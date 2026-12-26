package com.mockinterview.notification

import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.resume.infra.TestPdfs
import com.mockinterview.support.AuthSupport
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.UUID

/**
 * REQ-NTF-01, 02 알림. 오래 걸리는 작업(공고 분석, 이력서 경험 추출, 면접 평가)이 끝나거나 이용권이 바뀌면 알림을 남기고,
 * 사용자는 목록, 안 읽은 수, 읽음 처리를 쓴다.
 */
class NotificationIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var jsonMapper: JsonMapper

    @AfterEach
    fun resetFake() = fake.reset()

    private fun notifications(session: Session): JsonNode {
        val response = mockMvc.get("/api/notifications") { cookie(session.accessCookie) }.andReturn().response
        check(response.status == 200) { "알림 조회 실패: ${response.status} ${response.contentAsString}" }
        return jsonMapper.readTree(response.contentAsString)
    }

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    private fun kinds(session: Session) = notifications(session)["items"].items().map { it["kind"].stringValue() }

    @Test
    fun `REQ-NTF-01 공고 역량 분석이 끝나면 알림을 남기고, 누르면 갈 공고 상세 주소와 문구를 준다`() {
        val user = mockMvc.signupSession("user@example.com")

        val postingId = mockMvc.registerPosting(user).postingId()

        val list = notifications(user)
        list["unreadCount"].intValue() shouldBe 1
        val item = list["items"].items().single()
        item["kind"].stringValue() shouldBe "POSTING_ANALYZED"
        item["title"].stringValue() shouldBe "공고 역량 분석이 끝났습니다"
        item["link"].stringValue() shouldBe "/job-postings/$postingId"
        item["read"].booleanValue() shouldBe false
    }

    @Test
    fun `REQ-NTF-01 공고 분석이 실패해도 알림을 남겨 다시 분석하라고 알린다`() {
        val user = mockMvc.signupSession("user@example.com")
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON)

        mockMvc.registerPosting(user)

        val item = notifications(user)["items"].items().single()
        item["kind"].stringValue() shouldBe "POSTING_ANALYSIS_FAILED"
        item["body"].stringValue() shouldContain "다시 분석"
    }

    @Test
    fun `REQ-NTF-01 이력서 경험 추출이 끝나면 알림을 남긴다`() {
        val user = mockMvc.signupSession("user@example.com")

        val response = mockMvc.multipart("/api/resumes") {
            cookie(user.accessCookie)
            file(MockMultipartFile("file", "resume.pdf", "application/pdf", TestPdfs.korean("결제 시스템 개편을 맡아 응답 시간을 40% 줄였습니다.")))
        }.andReturn().response
        val resumeId = jsonMapper.readTree(response.contentAsString)["id"].longValue()

        val item = notifications(user)["items"].items().single()
        item["kind"].stringValue() shouldBe "RESUME_ANALYZED"
        item["link"].stringValue() shouldBe "/resumes/$resumeId"
    }

    @Test
    fun `REQ-NTF-01 면접 평가가 끝나면 리포트 주소로 알림을 남긴다 (면접 시작의 이용권 차감은 알리지 않는다)`() {
        val started = mockMvc.startedInterview()

        mockMvc.finishInterview(started.session, started.interviewId)

        val items = notifications(started.session)["items"].items()
        items.map { it["kind"].stringValue() } shouldContainExactly listOf("REPORT_READY", "POSTING_ANALYZED") // 최신순
        items[0]["link"].stringValue() shouldBe "/interviews/${started.interviewId}/report"
    }

    @Test
    fun `REQ-NTF-01 이용권을 충전하거나 운영자가 지급, 회수하면 수량과 함께 알린다 (가입 지급은 알리지 않는다)`() {
        val user = mockMvc.signupSession("user@example.com")
        mockMvc.post("/api/credits/purchases") {
            cookie(user.accessCookie)
            header("Idempotency-Key", "key-1")
            contentType = MediaType.APPLICATION_JSON
            content = """{"bundle":5}"""
        }.andReturn().response.status shouldBe 200
        clock.advance(Duration.ofMinutes(1))
        val admin = mockMvc.signupSession(AuthSupport.ADMIN_EMAIL)
        for ((action, amount) in listOf("GRANT" to 2, "REVOKE" to 1)) {
            clock.advance(Duration.ofMinutes(1))
            mockMvc.post("/api/admin/credits/adjustments") {
                cookie(admin.accessCookie)
                header("Idempotency-Key", UUID.randomUUID().toString())
                contentType = MediaType.APPLICATION_JSON
                content = """{"email":"user@example.com","action":"$action","amount":$amount,"reason":"이벤트 보상"}"""
            }.andReturn().response.status shouldBe 200
        }

        val items = notifications(user)["items"].items()
        items.map { it["kind"].stringValue() } shouldContainExactly listOf("CREDIT_REVOKED", "CREDIT_GRANTED", "CREDIT_PURCHASED")
        items.map { it["title"].stringValue() } shouldContainExactly listOf(
            "운영자가 이용권 1개를 회수했습니다",
            "운영자가 이용권 2개를 지급했습니다",
            "이용권 5개를 충전했습니다",
        )
        items[0]["link"].stringValue() shouldBe "/credits"
    }

    @Test
    fun `REQ-NTF-02 하나를 읽음으로 바꾸면 안 읽은 수가 줄고, 모두 읽음으로 바꾸면 0이 된다`() {
        val user = mockMvc.signupSession("user@example.com")
        repeat(3) {
            clock.advance(Duration.ofMinutes(1))
            mockMvc.registerPosting(user)
        }
        val first = notifications(user)["items"][0]["id"].longValue()

        mockMvc.post("/api/notifications/$first/read") { cookie(user.accessCookie) }.andReturn().response.status shouldBe 204
        notifications(user)["unreadCount"].intValue() shouldBe 2
        notifications(user)["items"][0]["read"].booleanValue() shouldBe true

        mockMvc.post("/api/notifications/read-all") { cookie(user.accessCookie) }.andReturn().response.status shouldBe 204
        notifications(user)["unreadCount"].intValue() shouldBe 0
    }

    @Test
    fun `REQ-NTF-02 남의 알림은 읽음으로 바꿀 수 없고(404), 로그인하지 않으면 401이다`() {
        val owner = mockMvc.signupSession("owner@example.com")
        val other = mockMvc.signupSession("other@example.com")
        mockMvc.registerPosting(owner)
        val id = notifications(owner)["items"][0]["id"].longValue()

        mockMvc.post("/api/notifications/$id/read") { cookie(other.accessCookie) }.andReturn().response.status shouldBe 404
        kinds(other).shouldBeEmpty()
        notifications(owner)["unreadCount"].intValue() shouldBe 1
        mockMvc.get("/api/notifications").andReturn().response.status shouldBe 401
    }

    @Test
    fun `REQ-NTF-02 경계 목록은 최신 30개까지 보여 주고, 안 읽은 수는 전체에서 센다`() {
        val user = mockMvc.signupSession("user@example.com")
        repeat(31) {
            // 하루 분석 상한(20회, REQ-LLM-08)에 걸리지 않게 중간에 횟수를 비운다. 이 테스트는 알림 개수만 본다
            if (it == 20) jdbc.update("DELETE FROM daily_analysis_usage")
            clock.advance(Duration.ofSeconds(1))
            mockMvc.registerPosting(user)
        }

        val list = notifications(user)
        list["items"].size() shouldBe 30
        list["unreadCount"].intValue() shouldBe 31
    }

    @Test
    fun `REQ-RET-03 내 데이터를 지우면 알림도 함께 지운다`() {
        val user = mockMvc.signupSession("user@example.com")
        mockMvc.registerPosting(user)

        mockMvc.delete("/api/me/data") { cookie(user.accessCookie) }.andReturn().response.status shouldBe 204

        kinds(user).shouldBeEmpty()
    }
}
