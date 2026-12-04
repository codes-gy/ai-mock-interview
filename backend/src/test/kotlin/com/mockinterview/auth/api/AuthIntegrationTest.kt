package com.mockinterview.auth.api

import com.mockinterview.support.AuthSupport.ACCESS_COOKIE
import com.mockinterview.support.AuthSupport.ADMIN_EMAIL
import com.mockinterview.support.AuthSupport.PASSWORD
import com.mockinterview.support.AuthSupport.REFRESH_COOKIE
import com.mockinterview.support.AuthSupport.login
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.setCookieHeader
import com.mockinterview.support.AuthSupport.signup
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.security.MessageDigest
import java.time.Duration
import java.util.HexFormat

class AuthIntegrationTest : IntegrationTest() {

    @org.springframework.beans.factory.annotation.Autowired
    lateinit var authProperties: com.mockinterview.auth.application.AuthProperties

    private companion object {
        val REUSE_GRACE: Duration = Duration.ofSeconds(10)
    }

    // ── REQ-AUTH-01 가입 ─────────────────────────────────────────────

    @Test
    fun `REQ-AUTH-01 이메일과 비밀번호로 가입하면 201과 내 정보를 돌려주고 로그인 쿠키를 설정한다`() {
        val response = mockMvc.signup("new@example.com")

        response.status shouldBe 201
        response.contentAsString shouldContain "\"email\":\"new@example.com\""
        response.contentAsString shouldContain "\"role\":\"USER\""
        response.contentAsString shouldContain "\"isDemo\":false"
        response.contentAsString shouldNotContain "password"
    }

    @Test
    fun `REQ-AUTH-01 중복 이메일은 409 DUPLICATE (대소문자만 다른 이메일 포함)`() {
        mockMvc.signup("dup@example.com").status shouldBe 201

        listOf("dup@example.com", "DUP@Example.com").forEach { email ->
            val response = mockMvc.signup(email)
            response.status shouldBe 409
            response.contentAsString shouldContain "\"code\":\"DUPLICATE\""
        }
    }

    @Test
    fun `REQ-AUTH-01 잘못된 이메일 형식은 400 VALIDATION_FAILED`() {
        listOf("not-an-email", "user@", "user@example", "").forEach { email ->
            val response = mockMvc.signup(email)
            response.status shouldBe 400
            response.contentAsString shouldContain "\"code\":\"VALIDATION_FAILED\""
        }
    }

    @Test
    fun `REQ-AUTH-01 비밀번호 7자는 400, 8자는 가입된다`() {
        mockMvc.signup("seven@example.com", "a".repeat(7)).status shouldBe 400
        mockMvc.signup("eight@example.com", "a".repeat(8)).status shouldBe 201
    }

    @Test
    fun `REQ-AUTH-01 비밀번호 72자는 가입되고 73자는 400`() {
        mockMvc.signup("p72@example.com", "a".repeat(72)).status shouldBe 201
        mockMvc.signup("p73@example.com", "a".repeat(73)).status shouldBe 400
    }

    @Test
    fun `REQ-AUTH-01 비밀번호는 BCrypt 해시로만 저장한다`() {
        mockMvc.signup("hash@example.com")

        val stored = jdbc.queryForObject("SELECT password_hash FROM users WHERE email = 'hash@example.com'", String::class.java)!!
        stored shouldStartWith "\$2"
        stored shouldNotContain PASSWORD
    }

    @Test
    fun `REQ-AUTH-01 본문이 없거나 필드가 빠지면 400`() {
        mockMvc.post("/api/auth/signup") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"x@example.com"}"""
        }.andExpect { status { isBadRequest() }; jsonPath("$.code") { value("VALIDATION_FAILED") } }
    }

    // ── REQ-AUTH-02 로그인, 로그아웃, 토큰 ─────────────────────────────

    @Test
    fun `REQ-AUTH-02 로그인 후 보호된 API에 접근할 수 있다`() {
        mockMvc.signup("me@example.com")
        val session = mockMvc.login("me@example.com").also { it.status shouldBe 200 }.session()

        mockMvc.get("/api/me") { cookie(session.accessCookie) }.andExpect {
            status { isOk() }
            jsonPath("$.email") { value("me@example.com") }
            jsonPath("$.role") { value("USER") }
            jsonPath("$.isDemo") { value(false) }
        }
    }

    @Test
    fun `REQ-AUTH-02 로그인 이메일은 대소문자와 앞뒤 공백을 무시한다`() {
        mockMvc.signup("case@example.com")
        mockMvc.login("  CASE@Example.com ").status shouldBe 200
    }

    @Test
    fun `REQ-AUTH-02 로그인 없이 보호된 API를 부르면 401`() {
        mockMvc.get("/api/me").andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHENTICATED") }
        }
    }

    @Test
    fun `REQ-AUTH-02 틀린 비밀번호와 없는 계정은 같은 401 응답으로 계정 존재 여부를 노출하지 않는다`() {
        mockMvc.signup("exists@example.com")

        val wrongPassword = mockMvc.login("exists@example.com", "wrong-password")
        val noAccount = mockMvc.login("nobody@example.com", "wrong-password")

        wrongPassword.status shouldBe 401
        noAccount.status shouldBe 401
        wrongPassword.contentAsString shouldContain "\"code\":\"UNAUTHENTICATED\""
        wrongPassword.contentAsString shouldBe noAccount.contentAsString
        wrongPassword.getHeaders("Set-Cookie").filter { it.startsWith("$ACCESS_COOKIE=") && !it.contains("Max-Age=0") } shouldBe emptyList()
    }

    @Test
    fun `REQ-AUTH-02 72바이트를 넘는 비밀번호로 로그인하면 오류 없이 401`() {
        mockMvc.signup("long@example.com")
        mockMvc.login("long@example.com", "가".repeat(30)).status shouldBe 401
    }

    @Test
    fun `REQ-AUTH-02 액세스 토큰 쿠키는 HttpOnly Secure SameSite=Lax, 15분, 경로 루트`() {
        val header = mockMvc.signup("cookie@example.com").setCookieHeader(ACCESS_COOKIE)

        header shouldContain "HttpOnly"
        header shouldContain "Secure"
        header shouldContain "SameSite=Lax"
        header shouldContain "Path=/;"
        header shouldContain "Max-Age=900"
    }

    @Test
    fun `REQ-AUTH-02 리프레시 토큰 쿠키는 HttpOnly Secure SameSite=Lax, 14일, 경로 api-auth`() {
        val response = mockMvc.signup("refresh-cookie@example.com")
        val header = response.setCookieHeader(REFRESH_COOKIE)

        header shouldContain "HttpOnly"
        header shouldContain "Secure"
        header shouldContain "SameSite=Lax"
        header shouldContain "Path=/api/auth"
        header shouldContain "Max-Age=${Duration.ofDays(14).seconds}"
        // 256비트 이상의 무작위 값 (base64url 43자 이상)
        (response.session().refresh.length >= 43) shouldBe true
    }

    @Test
    fun `REQ-AUTH-02 DB에는 리프레시 토큰 원문이 아니라 해시만 저장한다`() {
        val session = mockMvc.signupSession("stored@example.com")

        val hashes = jdbc.queryForList("SELECT token_hash FROM refresh_tokens", String::class.java)
        hashes shouldBe listOf(sha256(session.refresh))
    }

    @Test
    fun `REQ-AUTH-02 액세스 토큰은 15분이 지나면 401, 직전까지는 유효하다`() {
        val session = mockMvc.signupSession("expire@example.com")

        clock.advance(Duration.ofMinutes(15).minusSeconds(1))
        mockMvc.get("/api/me") { cookie(session.accessCookie) }.andExpect { status { isOk() } }

        clock.advance(Duration.ofSeconds(1))
        mockMvc.get("/api/me") { cookie(session.accessCookie) }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHENTICATED") }
        }
    }

    @Test
    fun `REQ-AUTH-02 리프레시하면 새 액세스 토큰과 새 리프레시 토큰을 받고 이전 리프레시 토큰은 교체된다`() {
        val session = mockMvc.signupSession("rotate@example.com")
        clock.advance(Duration.ofMinutes(20))

        val refreshed = mockMvc.post("/api/auth/refresh") { cookie(session.refreshCookie) }
            .andExpect { status { isNoContent() } }.andReturn().response.session()

        refreshed.refresh shouldNotBe session.refresh
        mockMvc.get("/api/me") { cookie(refreshed.accessCookie) }.andExpect { status { isOk() } }
        jdbc.queryForObject(
            "SELECT replaced_at IS NOT NULL FROM refresh_tokens WHERE token_hash = ?", Boolean::class.java, sha256(session.refresh),
        ) shouldBe true
    }

    @Test
    fun `REQ-AUTH-02 이미 교체된 리프레시 토큰을 다시 쓰면 401이고 같은 계열 토큰을 모두 폐기한다`() {
        val session = mockMvc.signupSession("reuse@example.com")
        val rotated = mockMvc.post("/api/auth/refresh") { cookie(session.refreshCookie) }
            .andReturn().response.session()

        // 탈취된 이전 토큰이 유예 시간(10초)이 지난 뒤 다시 쓰인다
        clock.advance(REUSE_GRACE.plusMillis(1))
        mockMvc.post("/api/auth/refresh") { cookie(session.refreshCookie) }.andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHENTICATED") }
        }
        // 정상 사용자가 가진 최신 토큰도 함께 폐기되었다
        mockMvc.post("/api/auth/refresh") { cookie(rotated.refreshCookie) }.andExpect { status { isUnauthorized() } }
        jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE revoked_at IS NULL", Int::class.java) shouldBe 0
    }

    @Test
    fun `REQ-AUTH-02 재사용 탐지는 다른 로그인 계열의 토큰을 폐기하지 않는다`() {
        val first = mockMvc.signupSession("family@example.com")
        val second = mockMvc.login("family@example.com").session()
        mockMvc.post("/api/auth/refresh") { cookie(first.refreshCookie) }
        clock.advance(REUSE_GRACE.plusMillis(1))
        mockMvc.post("/api/auth/refresh") { cookie(first.refreshCookie) }.andExpect { status { isUnauthorized() } }

        mockMvc.post("/api/auth/refresh") { cookie(second.refreshCookie) }.andExpect { status { isNoContent() } }
    }

    // ── REQ-AUTH-02 동시 갱신 유예 (Issue #31) ─────────────────────────

    private fun refresh(session: com.mockinterview.support.AuthSupport.Session) =
        mockMvc.post("/api/auth/refresh") { cookie(session.refreshCookie) }.andReturn().response

    private fun activeTokens() = jdbc.queryForObject("SELECT count(*) FROM refresh_tokens WHERE revoked_at IS NULL", Int::class.java)

    @Test
    fun `REQ-AUTH-02 교체된 지 10초 이내의 토큰이 다시 오면 같은 계열에 새 토큰을 발급하고 계열을 폐기하지 않는다`() {
        val session = mockMvc.signupSession("grace@example.com")
        val first = refresh(session).also { it.status shouldBe 204 }.session()

        clock.advance(Duration.ofSeconds(3))
        val second = refresh(session).also { it.status shouldBe 204 }.session()

        second.refresh shouldNotBe first.refresh
        mockMvc.get("/api/me") { cookie(second.accessCookie) }.andExpect { status { isOk() } }
        // 먼저 갱신한 탭의 토큰도 그대로 쓸 수 있다
        refresh(first).status shouldBe 204
        refresh(second).status shouldBe 204
        jdbc.queryForObject("SELECT count(DISTINCT family_id) FROM refresh_tokens", Int::class.java) shouldBe 1
    }

    @Test
    fun `REQ-AUTH-02 경계 교체 후 정확히 10초에 다시 오면 유예로 새 토큰을 발급한다`() {
        val session = mockMvc.signupSession("grace-edge@example.com")
        val rotated = refresh(session).session()

        clock.advance(REUSE_GRACE)

        refresh(session).status shouldBe 204
        refresh(rotated).status shouldBe 204
    }

    @Test
    fun `REQ-AUTH-02 경계 교체 후 10초 1ms에 다시 오면 재사용으로 보고 계열을 폐기하고 401`() {
        val session = mockMvc.signupSession("grace-over@example.com")
        val rotated = refresh(session).session()

        clock.advance(REUSE_GRACE.plusMillis(1))

        refresh(session).status shouldBe 401
        refresh(rotated).status shouldBe 401
        activeTokens() shouldBe 0
    }

    @Test
    fun `REQ-AUTH-02 로그아웃한 토큰은 유예 시간 안이어도 401`() {
        val session = mockMvc.signupSession("grace-logout@example.com")
        val rotated = refresh(session).session()
        mockMvc.post("/api/auth/logout") { cookie(rotated.accessCookie, rotated.refreshCookie) }.andExpect { status { isNoContent() } }

        clock.advance(Duration.ofSeconds(1))

        refresh(session).status shouldBe 401
        refresh(rotated).status shouldBe 401
        activeTokens() shouldBe 0
    }

    @Test
    fun `REQ-AUTH-02 만료된 토큰은 교체 후 유예 시간 안이어도 401`() {
        val session = mockMvc.signupSession("grace-expired@example.com")
        clock.advance(Duration.ofDays(14).minusSeconds(5))
        refresh(session).status shouldBe 204

        clock.advance(Duration.ofSeconds(5)) // 교체 후 5초(유예 안), 발급 후 정확히 14일(만료)

        refresh(session).status shouldBe 401
    }

    @Test
    fun `REQ-AUTH-02 유예 시간 기본값은 10초다`() {
        authProperties.refreshReuseGrace shouldBe REUSE_GRACE
    }

    @Test
    fun `REQ-AUTH-02 리프레시 토큰은 14일 직전까지 쓸 수 있고 14일이 지나면 401`() {
        val a = mockMvc.signupSession("r14a@example.com")
        val b = mockMvc.signupSession("r14b@example.com")

        clock.advance(Duration.ofDays(14).minusSeconds(1))
        mockMvc.post("/api/auth/refresh") { cookie(a.refreshCookie) }.andExpect { status { isNoContent() } }

        clock.advance(Duration.ofSeconds(1))
        mockMvc.post("/api/auth/refresh") { cookie(b.refreshCookie) }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `REQ-AUTH-02 리프레시 쿠키가 없거나 모르는 값이면 401`() {
        mockMvc.post("/api/auth/refresh").andExpect { status { isUnauthorized() } }
        mockMvc.post("/api/auth/refresh") { cookie(jakarta.servlet.http.Cookie(REFRESH_COOKIE, "unknown")) }
            .andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `REQ-AUTH-02 로그아웃하면 두 쿠키를 지우고 리프레시 토큰을 폐기한다`() {
        val session = mockMvc.signupSession("logout@example.com")

        val response = mockMvc.post("/api/auth/logout") { cookie(session.accessCookie, session.refreshCookie) }
            .andExpect { status { isNoContent() } }.andReturn().response

        response.setCookieHeader(ACCESS_COOKIE) shouldContain "Max-Age=0"
        response.setCookieHeader(REFRESH_COOKIE) shouldContain "Max-Age=0"
        response.setCookieHeader(REFRESH_COOKIE) shouldContain "Path=/api/auth"
        mockMvc.post("/api/auth/refresh") { cookie(session.refreshCookie) }.andExpect { status { isUnauthorized() } }
    }

    @Test
    fun `REQ-AUTH-02 로그인하지 않은 상태의 로그아웃도 204로 처리한다`() {
        mockMvc.post("/api/auth/logout").andExpect { status { isNoContent() } }
    }

    // ── REQ-AUTH-04 역할 ──────────────────────────────────────────────

    @Test
    fun `REQ-AUTH-04 일반 사용자가 운영자 API를 호출하면 403 FORBIDDEN`() {
        val user = mockMvc.signupSession("plain@example.com")

        mockMvc.get("/api/admin/ping") { cookie(user.accessCookie) }.andExpect {
            status { isForbidden() }
            content { contentTypeCompatibleWith("application/problem+json") }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
    }

    @Test
    fun `REQ-AUTH-04 ADMIN_EMAILS에 있는 이메일로 가입한 사용자는 운영자 API를 호출할 수 있다`() {
        val admin = mockMvc.signup(ADMIN_EMAIL)
        admin.contentAsString shouldContain "\"role\":\"ADMIN\""

        mockMvc.get("/api/admin/ping") { cookie(admin.session().accessCookie) }.andExpect { status { isOk() } }
    }

    @Test
    fun `REQ-AUTH-04 로그인하지 않고 운영자 API를 호출하면 401`() {
        mockMvc.get("/api/admin/ping").andExpect { status { isUnauthorized() } }
    }

    // ── REQ-AUTH-05 데모 로그인 ───────────────────────────────────────

    @Test
    fun `REQ-AUTH-05 데모 로그인 한 번으로 로그인되고 데모 사용자로 표시된다`() {
        val response = mockMvc.post("/api/auth/demo").andExpect {
            status { isOk() }
            jsonPath("$.isDemo") { value(true) }
            jsonPath("$.role") { value("USER") }
        }.andReturn().response

        mockMvc.get("/api/me") { cookie(response.session().accessCookie) }.andExpect {
            status { isOk() }
            jsonPath("$.isDemo") { value(true) }
        }
    }

    @Test
    fun `REQ-AUTH-05 데모 로그인을 여러 번 해도 같은 공용 데모 계정 하나를 쓴다`() {
        val first = mockMvc.post("/api/auth/demo").andReturn().response.contentAsString
        val second = mockMvc.post("/api/auth/demo").andReturn().response.contentAsString

        first shouldBe second
        jdbc.queryForObject("SELECT count(*) FROM users WHERE is_demo", Int::class.java) shouldBe 1
    }

    @Test
    fun `REQ-AUTH-05 데모 계정에는 비밀번호로 로그인할 수 없다`() {
        val email = mockMvc.post("/api/auth/demo").andReturn().response.contentAsString
            .substringAfter("\"email\":\"").substringBefore("\"")

        mockMvc.login(email, PASSWORD).status shouldBe 401
    }

    // ── ADR-003 Origin 검사 ───────────────────────────────────────────

    @Test
    fun `TECH 상태를 바꾸는 요청의 Origin이 프론트 출처와 다르면 403 FORBIDDEN (ADR-003)`() {
        mockMvc.post("/api/auth/demo") { header("Origin", "https://evil.example.com") }.andExpect {
            status { isForbidden() }
            jsonPath("$.code") { value("FORBIDDEN") }
        }
        mockMvc.post("/api/auth/signup") {
            header("Origin", "http://localhost:3001")
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"o@example.com","password":"$PASSWORD"}"""
        }.andExpect { status { isForbidden() } }
        jdbc.queryForObject("SELECT count(*) FROM users", Int::class.java) shouldBe 0
    }

    @Test
    fun `TECH 프론트 출처의 요청, Origin이 없는 요청, 조회 요청은 Origin 검사를 통과한다 (ADR-003)`() {
        mockMvc.post("/api/auth/demo") { header("Origin", "http://localhost:3000") }.andExpect { status { isOk() } }
        mockMvc.post("/api/auth/demo").andExpect { status { isOk() } }
        mockMvc.get("/api/system/info") { header("Origin", "https://evil.example.com") }.andExpect { status { isOk() } }
    }

    private fun sha256(value: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.toByteArray()))
}
