package com.mockinterview.auth.api

import com.mockinterview.support.AuthSupport.PASSWORD
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.post

/** REQ-AUTH-06 실제 요청 경로에서 로그인과 가입 횟수 제한 */
@TestPropertySource(properties = ["app.auth-throttle.signups-per-ip=5", "app.auth-throttle.proxy-secret=integration-proxy-secret-integration"])
class AuthThrottleIntegrationTest : IntegrationTest() {

    private fun send(path: String, email: String, password: String = PASSWORD, ip: String? = null): MockHttpServletResponse =
        mockMvc.post("/api/auth/$path") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$email","password":"$password"}"""
            ip?.let {
                header("X-Proxy-Secret", "integration-proxy-secret-integration")
                header("X-Client-IP", it)
            }
        }.andReturn().response

    @Test
    fun `REQ-AUTH-06 5번 틀리면 맞는 비밀번호도 429 RATE_LIMITED이고 다른 IP에서는 로그인된다`() {
        send("signup", "user@example.com", ip = "203.0.113.1").status shouldBe 201
        repeat(5) { send("login", "user@example.com", "wrong-password", "203.0.113.1").status shouldBe 401 }

        val blocked = send("login", "user@example.com", ip = "203.0.113.1")
        blocked.status shouldBe 429
        blocked.contentAsString shouldContain "RATE_LIMITED"
        blocked.getCookie("access_token") shouldBe null
        send("login", "user@example.com", ip = "203.0.113.2").status shouldBe 200
    }

    @Test
    fun `REQ-AUTH-06 없는 이메일도 똑같이 막아 계정이 있는지 드러내지 않는다`() {
        send("signup", "exists@example.com", ip = "203.0.113.1").status shouldBe 201
        fun statuses(email: String) = (1..6).map { send("login", email, "wrong-password", "203.0.113.1") }.map { it.status to it.contentAsString }

        statuses("nobody@example.com") shouldBe statuses("exists@example.com")
    }

    @Test
    fun `REQ-AUTH-06 같은 IP에서 6번째 가입은 429이고 계정을 만들지 않는다`() {
        (1..5).forEach { send("signup", "u$it@example.com", ip = "203.0.113.1").status shouldBe 201 }
        send("signup", "u1@example.com", ip = "203.0.113.2").status shouldBe 409

        send("signup", "u6@example.com", ip = "203.0.113.1").status shouldBe 429
        jdbc.queryForObject("SELECT COUNT(*) FROM users", Long::class.java) shouldBe 5
        send("signup", "u6@example.com", ip = "203.0.113.2").status shouldBe 201
    }
}
