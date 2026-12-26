package com.mockinterview.jobposting

import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.postingText
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import com.sun.net.httpserver.HttpServer
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import tools.jackson.databind.json.JsonMapper
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/**
 * REQ-JD-01 공고를 주소로 등록한다 (ADR-017). 실제 채용 사이트 대신 이 테스트가 띄운 로컬 HTTP 서버를 읽는다
 * (통합 테스트 설정은 내부 주소를 허용한다). 회사와 공고는 모두 가상이다.
 */
class JobPostingUrlIntegrationTest : IntegrationTest() {

    @Autowired lateinit var jsonMapper: JsonMapper

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply { start() }
    private val hits = AtomicInteger()
    private fun url(path: String) = "http://127.0.0.1:${server.address.port}$path"

    @AfterEach
    fun stop() = server.stop(0)

    private fun page(path: String, html: String, status: Int = 200) {
        server.createContext(path) { ex ->
            hits.incrementAndGet()
            val body = html.toByteArray()
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(status, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
    }

    private fun count() = jdbc.queryForObject("SELECT COUNT(*) FROM job_postings", Long::class.java)

    private val description = "주문과 결제 API를 설계하고 운영합니다. Kotlin과 Spring Boot 경력 3년 이상, 대규모 트래픽 장애 대응 경험이 있는 분을 찾습니다."

    @Test
    fun `REQ-JD-01 주소만 넣으면 서버가 페이지를 읽어 본문으로 저장하고, 상세에서 원문 주소와 읽어 온 본문을 함께 준다`() {
        val user = mockMvc.signupSession("user@example.com")
        page(
            "/jobs/1",
            """
            <html><head><title>채용</title><script type="application/ld+json">
            {"@context":"https://schema.org","@type":"JobPosting","title":"백엔드 개발자","hiringOrganization":{"@type":"Organization","name":"가상 커머스"},
             "description":"<p>$description</p>"}
            </script></head><body><nav>메뉴</nav><div id="app"></div></body></html>
            """.trimIndent(),
        )

        val response = mockMvc.registerPosting(user, rawText = null, url = "  ${url("/jobs/1")}  ", jobRole = "백엔드 개발자")

        response.status shouldBe 202
        val detail = jsonMapper.readTree(
            mockMvc.get("/api/job-postings/${response.postingId()}") { cookie(user.accessCookie) }.andReturn().response.contentAsString,
        )
        detail["sourceUrl"].stringValue() shouldBe url("/jobs/1")
        detail["rawText"].stringValue() shouldBe "백엔드 개발자\n가상 커머스\n$description"
        hits.get() shouldBe 1
    }

    @Test
    fun `REQ-LLM-08 하루 분석 횟수를 다 썼으면 페이지를 읽지 않고 바로 429다`() {
        val user = mockMvc.signupSession("user@example.com")
        page("/jobs/1", "<html><body><main><p>$description</p></main></body></html>")
        repeat(20) { mockMvc.registerPosting(user).status shouldBe 202 }

        mockMvc.registerPosting(user, rawText = null, url = url("/jobs/1")).status shouldBe 429

        hits.get() shouldBe 0
    }

    @Test
    fun `REQ-JD-01 구조화된 정보가 없는 일반 페이지도 화면 글자를 읽어 저장한다`() {
        val user = mockMvc.signupSession("user@example.com")
        page("/plain", "<html><head><title>백엔드 개발자 채용</title></head><body><header>로그인</header><main><p>$description</p></main></body></html>")

        val response = mockMvc.registerPosting(user, rawText = null, url = url("/plain"))

        response.status shouldBe 202
        jdbc.queryForObject("SELECT raw_text FROM job_postings", String::class.java) shouldBe "백엔드 개발자 채용\n$description"
    }

    @Test
    fun `REQ-JD-01 페이지가 오류로 응답하면 422 JOB_POSTING_FETCH_FAILED와 이유를 주고 아무것도 저장하지 않는다`() {
        val user = mockMvc.signupSession("user@example.com")
        page("/gone", "<html><body>없는 공고</body></html>", status = 404)

        val response = mockMvc.registerPosting(user, rawText = null, url = url("/gone"))

        response.status shouldBe 422
        response.contentAsString shouldContain """"code":"JOB_POSTING_FETCH_FAILED""""
        response.contentAsString shouldContain "HTTP 404"
        count() shouldBe 0L
    }

    @Test
    fun `REQ-JD-01 경계 읽은 본문이 50자보다 짧으면(로그인 화면 등) 422로 붙여 넣기를 안내하고 저장하지 않는다`() {
        val user = mockMvc.signupSession("user@example.com")
        page("/login", "<html><head><title>로그인</title></head><body><main><p>로그인이 필요합니다.</p></main></body></html>")

        val response = mockMvc.registerPosting(user, rawText = null, url = url("/login"))

        response.status shouldBe 422
        response.contentAsString shouldContain "공고 본문을 찾지 못했습니다"
        count() shouldBe 0L
    }

    @Test
    fun `REQ-JD-01 페이지를 읽지 못해 본문을 붙여 넣어 다시 보내면 페이지를 읽지 않고 그 본문으로 저장한다`() {
        val user = mockMvc.signupSession("user@example.com")
        page("/blocked", "<html><body>막힌 페이지</body></html>", status = 403)

        val response = mockMvc.registerPosting(user, rawText = "  ${postingText(80)}  ", url = url("/blocked"))

        response.status shouldBe 202
        hits.get() shouldBe 0
        jdbc.queryForObject("SELECT raw_text FROM job_postings", String::class.java) shouldBe postingText(80)
        jdbc.queryForObject("SELECT source_url FROM job_postings", String::class.java) shouldBe url("/blocked")
    }

    @Test
    fun `REQ-JD-01 주소가 없거나 http, https가 아니면 페이지를 읽지 않고 400 VALIDATION_FAILED`() {
        val user = mockMvc.signupSession("user@example.com")

        val missing = mockMvc.registerPosting(user, rawText = postingText(), url = null)
        missing.status shouldBe 400
        missing.contentAsString shouldContain "공고 주소를 입력해 주세요"

        val ftp = mockMvc.registerPosting(user, rawText = null, url = "ftp://jobs.example.com/1")
        ftp.status shouldBe 400
        ftp.contentAsString shouldContain """"code":"VALIDATION_FAILED""""
        count() shouldBe 0L
    }

    @Test
    fun `REQ-JD-01 경계 공고 페이지는 1분에 5번까지 읽고 6번째는 429, 붙여 넣은 본문 등록은 세지 않는다`() {
        val user = mockMvc.signupSession("user@example.com")
        page("/limit", "<html><body><main><p>$description</p></main></body></html>")

        repeat(5) { mockMvc.registerPosting(user, rawText = null, url = url("/limit")).status shouldBe 202 }
        val limited = mockMvc.registerPosting(user, rawText = null, url = url("/limit"))
        limited.status shouldBe 429
        limited.contentAsString shouldContain """"code":"RATE_LIMITED""""
        hits.get() shouldBe 5

        mockMvc.registerPosting(user, rawText = postingText(80), url = url("/limit")).status shouldBe 202
        clock.advance(java.time.Duration.ofMinutes(1))
        mockMvc.registerPosting(user, rawText = null, url = url("/limit")).status shouldBe 202
    }

    @Test
    fun `REQ-JD-01 주소 없이 본문으로 등록한 예전 공고는 상세의 원문 주소가 비어 있다`() {
        val user = mockMvc.signupSession("user@example.com")
        val id = mockMvc.registerPosting(user).postingId()
        jdbc.update("UPDATE job_postings SET source_url = NULL WHERE id = ?", id)

        val detail = mockMvc.get("/api/job-postings/$id") { cookie(user.accessCookie) }.andReturn().response.contentAsString

        detail shouldContain """"sourceUrl":null"""
        detail shouldStartWith "{"
    }
}
