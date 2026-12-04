package com.mockinterview.credit.api

import com.mockinterview.common.error.BusinessException
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.domain.RefundReason
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signup
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.CreditSupport.ledgerCount
import com.mockinterview.support.CreditSupport.ledgerTypes
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Duration

class CreditApiIntegrationTest : IntegrationTest() {

    @Autowired lateinit var credits: CreditService

    private fun userId(email: String): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email))

    // ── REQ-AUTH-01 가입 시 지급 ──────────────────────────────────────

    @Test
    fun `REQ-AUTH-01 가입하면 무료 이용권 3개를 받고 원장에 GRANT 1건이 남는다`() {
        val response = mockMvc.signup("new@example.com")

        response.status shouldBe 201
        val id = userId("new@example.com")
        jdbc.walletBalance(id) shouldBe 3
        jdbc.ledgerTypes(id) shouldBe listOf("GRANT")
        // 가입 응답에도 잔액이 들어 있다
        response.contentAsString.contains("\"creditBalance\":3") shouldBe true
    }

    @Test
    fun `REQ-AUTH-01 중복 이메일로 가입에 실패하면 원장에 변화가 없다`() {
        mockMvc.signup("dup@example.com").status shouldBe 201
        val before = jdbc.ledgerCount()

        mockMvc.signup("dup@example.com").status shouldBe 409

        jdbc.ledgerCount() shouldBe before
        jdbc.walletBalance(userId("dup@example.com")) shouldBe 3
    }

    @Test
    fun `REQ-AUTH-01 데모 계정도 처음 만들어질 때 일반 계정과 똑같이 3개를 받는다`() {
        val first = mockMvc.post("/api/auth/demo").andReturn().response
        first.status shouldBe 200
        mockMvc.post("/api/auth/demo").andReturn().response.status shouldBe 200 // 두 번째 로그인은 지급하지 않는다

        val id = userId("demo@mock-interview.app")
        jdbc.walletBalance(id) shouldBe 3
        jdbc.ledgerTypes(id) shouldBe listOf("GRANT")
    }

    // ── REQ-CRD-05 내역 조회 ─────────────────────────────────────────

    @Test
    fun `REQ-CRD-05 사용자는 자신의 원장 내역을 시간순으로 조회한다`() {
        val session = mockMvc.signupSession("history@example.com")
        val id = userId("history@example.com")
        clock.advance(Duration.ofMinutes(5))
        credits.deductForInterview(id, interviewId = 11)
        clock.advance(Duration.ofMinutes(5))
        credits.refundForInterview(id, interviewId = 11, reason = RefundReason.SYSTEM_FAILURE)
        mockMvc.signupSession("someone-else@example.com") // 다른 사람의 내역은 섞이지 않는다

        mockMvc.get("/api/credits/ledger") { cookie(session.accessCookie) }.andExpect {
            status { isOk() }
            jsonPath("$.balance") { value(3) }
            jsonPath("$.entries.length()") { value(3) }
            jsonPath("$.entries[0].type") { value("GRANT") }
            jsonPath("$.entries[0].amount") { value(3) }
            jsonPath("$.entries[0].createdAt") { value("2026-12-05T00:00:00Z") }
            jsonPath("$.entries[1].type") { value("USE") }
            jsonPath("$.entries[1].amount") { value(-1) }
            jsonPath("$.entries[1].interviewId") { value(11) }
            jsonPath("$.entries[1].createdAt") { value("2026-12-05T00:05:00Z") }
            jsonPath("$.entries[2].type") { value("REFUND") }
            jsonPath("$.entries[2].amount") { value(1) }
            jsonPath("$.entries[2].reason") { value("SYSTEM_FAILURE") }
            jsonPath("$.entries[2].createdAt") { value("2026-12-05T00:10:00Z") }
        }
    }

    @Test
    fun `REQ-CRD-05 로그인하지 않으면 내역을 조회할 수 없다`() {
        mockMvc.get("/api/credits/ledger").andExpect {
            status { isUnauthorized() }
            jsonPath("$.code") { value("UNAUTHENTICATED") }
        }
    }

    @Test
    fun `REQ-CRD-01 내 정보 응답에 이용권 잔액이 들어 있다`() {
        val session = mockMvc.signupSession("me@example.com")
        credits.deductForInterview(userId("me@example.com"), interviewId = 1)

        mockMvc.get("/api/me") { cookie(session.accessCookie) }.andExpect {
            status { isOk() }
            jsonPath("$.creditBalance") { value(2) }
        }
    }

    @Test
    fun `REQ-CRD-03 이용권을 모두 쓰면 잔액 0이 보이고 추가 차감은 402 CREDIT_INSUFFICIENT다`() {
        // 면접 시작 API(#9)가 생기기 전이므로 HTTP 402 응답은 면접 Issue에서 검증한다. 여기서는 오류 코드와 상세 문구를 확인한다
        val session = mockMvc.signup("broke@example.com").session()
        val id = userId("broke@example.com")
        repeat(3) { credits.deductForInterview(id, interviewId = 100L + it) }

        mockMvc.get("/api/me") { cookie(session.accessCookie) }.andExpect { jsonPath("$.creditBalance") { value(0) } }
        val error = shouldThrow<BusinessException> { credits.deductForInterview(id, interviewId = 200) }
        error.code.status.value() shouldBe 402
        error.message shouldBe "잔여 이용권 0개"
    }
}
