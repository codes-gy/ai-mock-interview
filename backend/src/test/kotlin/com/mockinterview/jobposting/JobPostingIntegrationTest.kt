package com.mockinterview.jobposting

import com.mockinterview.common.events.UserEventHub
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.postingText
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class JobPostingIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var hub: UserEventHub
    @Autowired lateinit var jsonMapper: JsonMapper

    @AfterEach
    fun cleanUp() {
        fake.reset()
        hub.closeAll()
    }

    private fun detail(session: com.mockinterview.support.AuthSupport.Session, id: Long): JsonNode =
        jsonMapper.readTree(
            mockMvc.get("/api/job-postings/$id") { cookie(session.accessCookie) }
                .andExpect { status { isOk() } }.andReturn().response.contentAsString,
        )

    // ───────────── REQ-JD-01 등록과 목록 ─────────────

    @Test
    fun `REQ-JD-01 등록하면 202와 분석 대기 상태를 돌려주고 목록에서 조회된다`() {
        val user = mockMvc.signupSession("user@example.com")
        jobExecutor.hold()

        val response = mockMvc.registerPosting(user, postingText(120), jobRole = "백엔드 개발자", years = 3)

        response.status shouldBe 202
        response.contentAsString shouldContain """"analysisStatus":"PENDING""""
        val id = response.postingId()
        response.getHeader("Location") shouldBe "/api/job-postings/$id"

        mockMvc.get("/api/job-postings") { cookie(user.accessCookie) }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].id") { value(id) }
            jsonPath("$[0].analysisStatus") { value("PENDING") }
            jsonPath("$[0].jobRole") { value("백엔드 개발자") }
            jsonPath("$[0].yearsOfExperience") { value(3) }
            jsonPath("$[0].competencyCount") { value(0) }
        }
    }

    @Test
    fun `REQ-JD-01 목록은 내 공고만 최신순으로 보여 준다`() {
        val user = mockMvc.signupSession("user@example.com")
        val other = mockMvc.signupSession("other@example.com")
        val first = mockMvc.registerPosting(user).postingId()
        clock.advance(java.time.Duration.ofMinutes(1))
        val second = mockMvc.registerPosting(user).postingId()
        mockMvc.registerPosting(other)

        mockMvc.get("/api/job-postings") { cookie(user.accessCookie) }.andExpect {
            jsonPath("$.length()") { value(2) }
            jsonPath("$[0].id") { value(second) }
            jsonPath("$[1].id") { value(first) }
        }
    }

    @Test
    fun `REQ-JD-01 공고 본문 길이 경계 - 49자 400, 50자 202, 10,000자 202, 10,001자 400`() {
        val user = mockMvc.signupSession("user@example.com")

        mockMvc.registerPosting(user, postingText(49)).status shouldBe 400
        mockMvc.registerPosting(user, postingText(50)).status shouldBe 202
        mockMvc.registerPosting(user, postingText(10_000)).status shouldBe 202
        val tooLong = mockMvc.registerPosting(user, postingText(10_001))
        tooLong.status shouldBe 400
        tooLong.contentAsString shouldContain """"code":"VALIDATION_FAILED""""

        jdbc.queryForObject("SELECT COUNT(*) FROM job_postings", Long::class.java) shouldBe 2L
    }

    @Test
    fun `REQ-JD-01 공백만 입력하면 400 VALIDATION_FAILED`() {
        val user = mockMvc.signupSession("user@example.com")

        val response = mockMvc.registerPosting(user, " \n\t ".repeat(30))

        response.status shouldBe 400
        response.contentAsString shouldContain """"code":"VALIDATION_FAILED""""
        jdbc.queryForObject("SELECT COUNT(*) FROM job_postings", Long::class.java) shouldBe 0L
    }

    @Test
    fun `REQ-JD-01 본문이 없거나 직무나 연차가 범위를 벗어나면 400`() {
        val user = mockMvc.signupSession("user@example.com")
        mockMvc.post("/api/job-postings") {
            cookie(user.accessCookie); contentType = org.springframework.http.MediaType.APPLICATION_JSON; content = "{}"
        }.andExpect { status { isBadRequest() } }
        mockMvc.registerPosting(user, years = 51).status shouldBe 400
        mockMvc.registerPosting(user, years = -1).status shouldBe 400
        mockMvc.registerPosting(user, jobRole = "가".repeat(51)).status shouldBe 400
    }

    @Test
    fun `REQ-JD-01 로그인하지 않으면 공고 API는 401`() {
        mockMvc.get("/api/job-postings").andExpect { status { isUnauthorized() } }
    }

    // ───────────── REQ-JD-02 비동기 역량 추출 (ADR-012) ─────────────

    @Test
    fun `REQ-JD-02 작업 실행기가 돌면 PENDING에서 DONE이 되고 역량 3–8개가 이름, 설명, 가중치와 함께 저장된다`() {
        val user = mockMvc.signupSession("user@example.com")
        jobExecutor.hold()
        val id = mockMvc.registerPosting(user).postingId()
        detail(user, id)["analysisStatus"].stringValue() shouldBe "PENDING"
        fake.receivedRequests() shouldHaveSize 0 // 요청 스레드에서는 LLM을 부르지 않는다

        jobExecutor.runQueued() shouldBe 1

        val body = detail(user, id)
        body["analysisStatus"].stringValue() shouldBe "DONE"
        body["analyzedAt"].stringValue() shouldBe DEFAULT_NOW.toString()
        val competencies = body["competencies"]
        competencies.size() shouldBeInRange 3..8
        (0 until competencies.size()).map { competencies[it] }.forEach {
            it["id"].longValue() // 질문 세트가 역량 ID로 연결된다
            it["name"].stringValue().isNotBlank() shouldBe true
            it["description"].stringValue().isNotBlank() shouldBe true
            it["weight"].intValue() shouldBeInRange 0..100
        }
        fake.receivedRequests().single().task shouldBe LlmTaskType.COMPETENCY_EXTRACTION
    }

    @Test
    fun `REQ-JD-02 REQ-LLM-03 가짜 LLM이 깨진 JSON만 돌려주면 1회 재요청 후 FAILED가 되고 역량은 없다`() {
        val user = mockMvc.signupSession("user@example.com")
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON)

        val id = mockMvc.registerPosting(user).postingId()

        val body = detail(user, id)
        body["analysisStatus"].stringValue() shouldBe "FAILED"
        body["competencies"].size() shouldBe 0
        fake.receivedRequests() shouldHaveSize 2 // 최초 + 스키마 재요청 1회
    }

    @Test
    fun `REQ-JD-02 REQ-LLM-03 첫 응답만 깨지고 재요청이 성공하면 DONE이다`() {
        val user = mockMvc.signupSession("user@example.com")
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON, times = 1)

        val id = mockMvc.registerPosting(user).postingId()

        detail(user, id)["analysisStatus"].stringValue() shouldBe "DONE"
    }

    @Test
    fun `REQ-JD-02 REQ-LLM-02 가짜 LLM 서버 오류가 재시도 후에도 계속되면 FAILED`() {
        val user = mockMvc.signupSession("user@example.com")
        fake.useScenario(FakeLlmScenario.SERVER_ERROR)

        val id = mockMvc.registerPosting(user).postingId()

        detail(user, id)["analysisStatus"].stringValue() shouldBe "FAILED"
        fake.receivedRequests() shouldHaveSize 3 // 최초 + 재시도 2회
    }

    @Test
    fun `REQ-JD-02 실패한 공고는 다시 분석을 요청할 수 있고 대기 중이거나 완료된 공고는 409`() {
        val user = mockMvc.signupSession("user@example.com")
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON, times = 2)
        val id = mockMvc.registerPosting(user).postingId()
        detail(user, id)["analysisStatus"].stringValue() shouldBe "FAILED"

        jobExecutor.hold()
        mockMvc.post("/api/job-postings/$id/analysis") { cookie(user.accessCookie) }.andExpect {
            status { isAccepted() }
            jsonPath("$.analysisStatus") { value("PENDING") }
        }
        mockMvc.post("/api/job-postings/$id/analysis") { cookie(user.accessCookie) }.andExpect {
            status { isConflict() }
            jsonPath("$.code") { value("INVALID_STATE") }
        }
        jobExecutor.runQueued()
        detail(user, id)["analysisStatus"].stringValue() shouldBe "DONE"
        mockMvc.post("/api/job-postings/$id/analysis") { cookie(user.accessCookie) }.andExpect { status { isConflict() } }
    }

    // ───────────── REQ-JD-04 직무와 연차 ─────────────

    @Test
    fun `REQ-JD-04 선택한 직무와 연차가 역량 추출 요청에 포함된다`() {
        val user = mockMvc.signupSession("user@example.com")

        mockMvc.registerPosting(user, jobRole = "데이터 엔지니어", years = 7)

        val request = fake.receivedRequests().single()
        request.parameters["jobRole"] shouldBe "데이터 엔지니어"
        request.parameters["yearsOfExperience"] shouldBe 7
        request.userPrompt shouldContain "데이터 엔지니어"
    }

    // ───────────── REQ-AUTH-03 소유권 ─────────────

    @Test
    fun `REQ-AUTH-03 REQ-JD-01 타인의 공고를 조회, 삭제, 재분석하면 404이고 공고는 그대로다`() {
        val owner = mockMvc.signupSession("owner@example.com")
        val other = mockMvc.signupSession("other@example.com")
        val id = mockMvc.registerPosting(owner).postingId()

        mockMvc.get("/api/job-postings/$id") { cookie(other.accessCookie) }.andExpect {
            status { isNotFound() }; jsonPath("$.code") { value("NOT_FOUND") }
        }
        mockMvc.delete("/api/job-postings/$id") { cookie(other.accessCookie) }.andExpect { status { isNotFound() } }
        mockMvc.post("/api/job-postings/$id/analysis") { cookie(other.accessCookie) }.andExpect { status { isNotFound() } }
        mockMvc.get("/api/job-postings/999999") { cookie(other.accessCookie) }.andExpect { status { isNotFound() } }

        detail(owner, id)["id"].longValue() shouldBe id
    }

    @Test
    fun `REQ-JD-01 내 공고를 삭제하면 역량도 함께 지워지고 다시 조회하면 404`() {
        val user = mockMvc.signupSession("user@example.com")
        val id = mockMvc.registerPosting(user).postingId()
        (jdbc.queryForObject("SELECT COUNT(*) FROM competencies", Long::class.java)!! > 0) shouldBe true

        mockMvc.delete("/api/job-postings/$id") { cookie(user.accessCookie) }.andExpect { status { isNoContent() } }

        mockMvc.get("/api/job-postings/$id") { cookie(user.accessCookie) }.andExpect { status { isNotFound() } }
        jdbc.queryForObject("SELECT COUNT(*) FROM competencies", Long::class.java) shouldBe 0L
    }

    // ───────────── SSE (ADR-012) ─────────────

    @Test
    fun `REQ-JD-02 분석 상태가 바뀌면 SSE 이벤트가 그 사용자의 모든 연결에만 전달된다`() {
        val owner = mockMvc.signupSession("owner@example.com")
        val other = mockMvc.signupSession("other@example.com")
        val ownerTab1 = mockMvc.get("/api/events") { cookie(owner.accessCookie) }
            .andExpect { request { asyncStarted() } }.andReturn()
        val ownerTab2 = mockMvc.get("/api/events") { cookie(owner.accessCookie) }.andReturn()
        val otherStream = mockMvc.get("/api/events") { cookie(other.accessCookie) }.andReturn()
        ownerTab1.response.contentType shouldContain "text/event-stream"

        val id = mockMvc.registerPosting(owner).postingId()

        listOf(ownerTab1, ownerTab2).forEach {
            val content = it.response.contentAsString
            content shouldContain "event:STATUS_CHANGED"
            content shouldContain """"resourceType":"JOB_POSTING""""
            content shouldContain """"resourceId":$id"""
            content shouldContain """"status":"DONE""""
        }
        otherStream.response.contentAsString shouldContain "event:CONNECTED"
        otherStream.response.contentAsString shouldNotContain "STATUS_CHANGED"
    }

    @Test
    fun `REQ-JD-02 분석이 실패해도 FAILED 이벤트를 보낸다`() {
        val owner = mockMvc.signupSession("owner@example.com")
        val stream = mockMvc.get("/api/events") { cookie(owner.accessCookie) }.andReturn()
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON)

        mockMvc.registerPosting(owner)

        stream.response.contentAsString shouldContain """"status":"FAILED""""
    }

    @Test
    fun `TECH 이벤트 스트림은 로그인이 필요하다`() {
        mockMvc.get("/api/events").andExpect { status { isUnauthorized() } }
    }

    // ───────────── REQ-AUTH-05 데모 계정 ─────────────

    @Test
    fun `REQ-AUTH-05 REQ-JD-02 데모 사용자도 공고를 등록하고 가짜 LLM으로 역량을 받는다`() {
        val demo = mockMvc.post("/api/auth/demo").andReturn().response.session()

        val id = mockMvc.registerPosting(demo).postingId()

        detail(demo, id)["analysisStatus"].stringValue() shouldBe "DONE"
    }
}
