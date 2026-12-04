package com.mockinterview.admin

import com.mockinterview.common.error.BusinessException
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.domain.AdminCreditAction
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.support.AuthSupport
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.CreditSupport.ledgerSum
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 운영자의 이용권 부여와 회수 (Issue #83, 기획서 6.8절 REQ-CRD-06, 07).
 * 원장은 추가만 한다. 회수도 음수 기록(ADMIN_REVOKE)을 더하는 방식이고 기존 기록은 고치지 않는다.
 * 회수는 지갑 행 잠금 안에서 잔액을 확인하므로 면접 시작 차감과 동시에 와도 잔액이 음수가 되지 않는다.
 */
class AdminCreditIntegrationTest : IntegrationTest() {

    @Autowired lateinit var credits: CreditService

    private fun admin() = mockMvc.signupSession(AuthSupport.ADMIN_EMAIL)

    private fun userId(email: String) = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!

    private fun adjust(
        session: Session?,
        email: String,
        action: String,
        amount: Int?,
        reason: String? = "고객 문의 대응",
        key: String? = UUID.randomUUID().toString(),
    ): MockHttpServletResponse = mockMvc.post("/api/admin/credits/adjustments") {
        session?.let { cookie(it.accessCookie) }
        key?.let { header("Idempotency-Key", it) }
        contentType = MediaType.APPLICATION_JSON
        content = jsonMapper().writeValueAsString(mapOf("email" to email, "action" to action, "amount" to amount, "reason" to reason))
    }.andReturn().response

    private fun lookup(session: Session?, email: String): MockHttpServletResponse =
        mockMvc.get("/api/admin/credits/users") {
            session?.let { cookie(it.accessCookie) }
            param("email", email)
        }.andReturn().response

    private fun adminEntries(userId: Long) = jdbc.queryForList(
        "SELECT type, amount, note, actor_id FROM credit_ledger WHERE user_id = ? AND type LIKE 'ADMIN_%' ORDER BY id", userId,
    )

    private fun ledgerCount(userId: Long) =
        jdbc.queryForObject("SELECT COUNT(*) FROM credit_ledger WHERE user_id = ?", Int::class.java, userId)!!

    // ── REQ-CRD-06 부여 ───────────────────────────────────────────────

    @Test
    fun `REQ-CRD-06 운영자가 이메일로 사용자를 찾아 부여하면 잔액이 늘고 원장에 운영자 지급 기록이 남는다`() {
        val admin = admin()
        mockMvc.signupSession("user@example.com")
        val uid = userId("user@example.com")
        lookup(admin, "user@example.com").json().let {
            it["userId"].longValue() shouldBe uid
            it["balance"].intValue() shouldBe 3
            it["demo"].booleanValue() shouldBe false
        }

        val response = adjust(admin, "USER@example.com ", "GRANT", 5, reason = "이벤트 보상")

        response.status shouldBe 200
        response.json()["balance"].intValue() shouldBe 8
        response.json()["replayed"].booleanValue() shouldBe false
        jdbc.walletBalance(uid) shouldBe 8
        jdbc.ledgerSum(uid) shouldBe 8
        val entry = adminEntries(uid).single()
        entry["type"] shouldBe "ADMIN_GRANT"
        entry["amount"] shouldBe 5
        entry["note"] shouldBe "이벤트 보상"
        entry["actor_id"] shouldBe userId(AuthSupport.ADMIN_EMAIL)
    }

    @Test
    fun `REQ-CRD-06 사용자의 이용권 내역에 운영자 지급과 회수가 사유와 함께 구분되어 보인다`() {
        val admin = admin()
        val user = mockMvc.signupSession("user@example.com")
        adjust(admin, "user@example.com", "GRANT", 2, reason = "보상").status shouldBe 200
        adjust(admin, "user@example.com", "REVOKE", 1, reason = "잘못 지급").status shouldBe 200

        val ledger = mockMvc.get("/api/credits/ledger") { cookie(user.accessCookie) }.andReturn().response.json()

        ledger["balance"].intValue() shouldBe 4
        val entries = (0 until ledger["entries"].size()).map { ledger["entries"][it] }
        entries.map { it["type"].stringValue() } shouldContainExactly listOf("GRANT", "ADMIN_GRANT", "ADMIN_REVOKE")
        entries.map { it["amount"].intValue() } shouldContainExactly listOf(3, 2, -1)
        entries[1]["note"].stringValue() shouldBe "보상"
        entries[2]["note"].stringValue() shouldBe "잘못 지급"
        // 사용자 화면에 운영자 정보는 내보내지 않는다
        ledger.toString() shouldNotContain AuthSupport.ADMIN_EMAIL
    }

    @Test
    fun `REQ-CRD-06 공용 데모 계정에도 부여할 수 있다`() {
        val admin = admin()
        mockMvc.post("/api/auth/demo").andReturn().response.status shouldBe 200
        val demoId = userId("demo@mock-interview.app")
        lookup(admin, "demo@mock-interview.app").json()["demo"].booleanValue() shouldBe true

        adjust(admin, "demo@mock-interview.app", "GRANT", 10, reason = "데모 계정 보충").status shouldBe 200

        jdbc.walletBalance(demoId) shouldBe 13
        jdbc.ledgerSum(demoId) shouldBe 13
    }

    @Test
    fun `REQ-CRD-06 운영자가 남긴 사유의 개인정보는 가려서 저장한다`() {
        val admin = admin()
        mockMvc.signupSession("user@example.com")

        adjust(admin, "user@example.com", "GRANT", 1, reason = "010-2345-6789로 요청 받음").status shouldBe 200

        val note = adminEntries(userId("user@example.com")).single()["note"] as String
        note shouldNotContain "2345-6789"
        note shouldContain "요청 받음"
    }

    // ── REQ-CRD-07 회수 ───────────────────────────────────────────────

    @Test
    fun `REQ-CRD-07 운영자가 회수하면 잔액이 줄고 원장에 운영자 회수 기록이 음수로 추가된다`() {
        val admin = admin()
        mockMvc.signupSession("user@example.com")
        val uid = userId("user@example.com")
        val before = jdbc.queryForList("SELECT id, type, amount FROM credit_ledger WHERE user_id = ? ORDER BY id", uid)

        val response = adjust(admin, "user@example.com", "REVOKE", 2, reason = "잘못 지급")

        response.status shouldBe 200
        response.json()["balance"].intValue() shouldBe 1
        jdbc.walletBalance(uid) shouldBe 1
        jdbc.ledgerSum(uid) shouldBe 1
        adminEntries(uid).single().let {
            it["type"] shouldBe "ADMIN_REVOKE"
            it["amount"] shouldBe -2
        }
        // 기존 기록은 그대로다 (추가 전용)
        jdbc.queryForList("SELECT id, type, amount FROM credit_ledger WHERE user_id = ? ORDER BY id", uid).take(before.size) shouldBe before
    }

    @Test
    fun `REQ-CRD-07 잔액보다 많이 회수하면 409로 거부하고 원장은 그대로다`() {
        val admin = admin()
        mockMvc.signupSession("user@example.com")
        val uid = userId("user@example.com")

        val response = adjust(admin, "user@example.com", "REVOKE", 4)

        response.status shouldBe 409
        response.json()["code"].stringValue() shouldBe "INVALID_STATE"
        response.json()["detail"].stringValue() shouldContain "3"
        jdbc.walletBalance(uid) shouldBe 3
        ledgerCount(uid) shouldBe 1
        adjust(admin, "user@example.com", "REVOKE", 3).status shouldBe 200 // 잔액과 같으면 허용, 0이 된다
        jdbc.walletBalance(uid) shouldBe 0
    }

    @Test
    fun `REQ-CRD-07 면접 시작 차감과 운영자 회수가 동시에 와도 잔액은 음수가 되지 않는다`() {
        val adminId = run { admin(); userId(AuthSupport.ADMIN_EMAIL) }
        repeat(ROUNDS) { round ->
            val email = "race-$round@example.com"
            mockMvc.signupSession(email)
            val uid = userId(email)
            // 잔액 1개로 맞춘다
            credits.adjustByAdmin(uid, adminId, AdminCreditAction.REVOKE, 2, "준비", "prep-$round")

            val outcomes = concurrently(
                { credits.deductForInterview(uid, interviewId = 50_000L + round).name },
                { credits.adjustByAdmin(uid, adminId, AdminCreditAction.REVOKE, 1, "회수", "race-$round").let { "REVOKED" } },
            )

            outcomes.count { it == "DEDUCTED" || it == "REVOKED" } shouldBe 1
            jdbc.walletBalance(uid)!! shouldBeGreaterThanOrEqual 0
            jdbc.walletBalance(uid) shouldBe 0
            jdbc.ledgerSum(uid) shouldBe 0
        }
    }

    // ── 실패, 경계 ─────────────────────────────────────────────────────

    @Test
    fun `REQ-CRD-06 REQ-AUTH-04 운영자가 아니면 403, 로그인하지 않았으면 401`() {
        val user = mockMvc.signupSession("user@example.com")

        adjust(user, "user@example.com", "GRANT", 1).status shouldBe 403
        lookup(user, "user@example.com").status shouldBe 403
        mockMvc.get("/api/admin/credits/adjustments") { cookie(user.accessCookie) }.andReturn().response.status shouldBe 403
        adjust(null, "user@example.com", "GRANT", 1).status shouldBe 401
        jdbc.walletBalance(userId("user@example.com")) shouldBe 3
    }

    @Test
    fun `REQ-CRD-06 없는 이메일은 404, 사유가 비었거나 멱등 키가 없으면 400`() {
        val admin = admin()
        mockMvc.signupSession("user@example.com")

        adjust(admin, "nobody@example.com", "GRANT", 1).status shouldBe 404
        lookup(admin, "nobody@example.com").status shouldBe 404
        adjust(admin, "user@example.com", "GRANT", 1, reason = "  ").let {
            it.status shouldBe 400
            it.json()["code"].stringValue() shouldBe "VALIDATION_FAILED"
        }
        adjust(admin, "user@example.com", "GRANT", 1, reason = null).status shouldBe 400
        adjust(admin, "user@example.com", "GRANT", 1, key = null).status shouldBe 400
        adjust(admin, "user@example.com", "TAKE", 1).status shouldBe 400
        jdbc.walletBalance(userId("user@example.com")) shouldBe 3
    }

    @Test
    fun `REQ-CRD-06 REQ-CRD-07 경계 수량 0과 101은 400, 1과 100은 허용`() {
        val admin = admin()
        mockMvc.signupSession("user@example.com")
        val uid = userId("user@example.com")

        listOf(0, 101, -1, null).forEach { adjust(admin, "user@example.com", "GRANT", it).status shouldBe 400 }
        listOf(0, 101).forEach { adjust(admin, "user@example.com", "REVOKE", it).status shouldBe 400 }
        jdbc.walletBalance(uid) shouldBe 3

        adjust(admin, "user@example.com", "GRANT", 1).status shouldBe 200
        adjust(admin, "user@example.com", "GRANT", 100).status shouldBe 200
        jdbc.walletBalance(uid) shouldBe 104
        adjust(admin, "user@example.com", "REVOKE", 100).status shouldBe 200
        adjust(admin, "user@example.com", "REVOKE", 1).status shouldBe 200
        jdbc.walletBalance(uid) shouldBe 3
    }

    @Test
    fun `REQ-CRD-06 같은 멱등 키로 다시 보내면 한 번만 반영하고, 같은 키를 다른 내용에 쓰면 409`() {
        val admin = admin()
        mockMvc.signupSession("user@example.com")
        val uid = userId("user@example.com")

        adjust(admin, "user@example.com", "GRANT", 5, key = "k-1").json()["replayed"].booleanValue() shouldBe false
        val again = adjust(admin, "user@example.com", "GRANT", 5, key = "k-1")

        again.status shouldBe 200
        again.json()["replayed"].booleanValue() shouldBe true
        again.json()["balance"].intValue() shouldBe 8
        jdbc.walletBalance(uid) shouldBe 8
        adminEntries(uid).size shouldBe 1
        adjust(admin, "user@example.com", "GRANT", 6, key = "k-1").let {
            it.status shouldBe 409
            it.json()["code"].stringValue() shouldBe "DUPLICATE"
        }
        adjust(admin, "user@example.com", "REVOKE", 5, key = "k-1").status shouldBe 409
        jdbc.walletBalance(uid) shouldBe 8
    }

    @Test
    fun `REQ-CRD-06 같은 멱등 키로 동시에 2건이 와도 한 번만 반영된다`() {
        val admin = admin()
        repeat(ROUNDS) { round ->
            val email = "twice-$round@example.com"
            mockMvc.signupSession(email)
            val uid = userId(email)

            val statuses = concurrently(
                { adjust(admin, email, "GRANT", 7, key = "same-$round").status.toString() },
                { adjust(admin, email, "GRANT", 7, key = "same-$round").status.toString() },
            )

            statuses shouldContainExactly listOf("200", "200")
            jdbc.walletBalance(uid) shouldBe 10
            jdbc.ledgerSum(uid) shouldBe 10
            adminEntries(uid).size shouldBe 1
        }
    }

    @Test
    fun `REQ-CRD-06 REQ-RET-02 탈퇴한 사용자의 운영자 지급 기록은 사용자 정보 없이 남고 처리한 운영자는 사용자 번호로만 남는다`() {
        val admin = admin()
        val user = mockMvc.signupSession("bye@example.com")
        val uid = userId("bye@example.com")
        val adminId = userId(AuthSupport.ADMIN_EMAIL)
        adjust(admin, "bye@example.com", "GRANT", 2).status shouldBe 200

        mockMvc.delete("/api/me") { cookie(user.accessCookie) }.andReturn().response.status shouldBe 204

        jdbc.queryForObject("SELECT COUNT(*) FROM credit_ledger WHERE user_id = ?", Int::class.java, uid) shouldBe 0
        val kept = jdbc.queryForList("SELECT user_id, actor_id, amount FROM credit_ledger WHERE type = 'ADMIN_GRANT'").single()
        kept["user_id"] shouldBe null
        kept["actor_id"] shouldBe adminId
        kept["amount"] shouldBe 2
        // 최근 처리 내역에도 사용자 번호가 비어 있고 이메일은 없다
        val recent = mockMvc.get("/api/admin/credits/adjustments") { cookie(admin.accessCookie) }.andReturn().response
        recent.json()[0]["userId"].isNull shouldBe true
        recent.contentAsString shouldNotContain "bye@example.com"
    }

    @Test
    fun `REQ-CRD-06 REQ-ADM-04 최근 처리 내역은 최신순이고 이메일 없이 사용자 번호와 운영자 번호만 보여 준다`() {
        val admin = admin()
        mockMvc.signupSession("a@example.com")
        mockMvc.signupSession("b@example.com")
        adjust(admin, "a@example.com", "GRANT", 1, reason = "첫째").status shouldBe 200
        clock.advance(java.time.Duration.ofSeconds(1))
        adjust(admin, "b@example.com", "REVOKE", 1, reason = "둘째").status shouldBe 200

        val recent = mockMvc.get("/api/admin/credits/adjustments") { cookie(admin.accessCookie) }.andReturn().response

        recent.status shouldBe 200
        val list = recent.json()
        list.size() shouldBe 2
        list[0]["reason"].stringValue() shouldBe "둘째"
        list[0]["action"].stringValue() shouldBe "REVOKE"
        list[0]["amount"].intValue() shouldBe 1
        list[0]["userId"].longValue() shouldBe userId("b@example.com")
        list[0]["adminId"].longValue() shouldBe userId(AuthSupport.ADMIN_EMAIL)
        list[1]["reason"].stringValue() shouldBe "첫째"
        recent.contentAsString shouldNotContain "@example.com"
    }

    private fun <T> concurrently(vararg tasks: () -> T): List<String> {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            val futures = tasks.map { task ->
                pool.submit(
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        try {
                            task().toString()
                        } catch (e: BusinessException) {
                            e.code.name
                        }
                    },
                )
            }
            return futures.map { it.get(30, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    private fun jsonMapper() = tools.jackson.databind.json.JsonMapper.builder().build()

    companion object {
        private const val ROUNDS = 5
    }
}
