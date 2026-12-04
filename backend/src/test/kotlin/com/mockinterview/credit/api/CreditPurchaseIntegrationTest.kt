package com.mockinterview.credit.api

import com.mockinterview.common.error.BusinessException
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.infra.FakePaymentGateway
import com.mockinterview.credit.infra.FakePaymentScenario
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.CreditSupport.insertBareUser
import com.mockinterview.support.CreditSupport.ledgerSum
import com.mockinterview.support.CreditSupport.ledgerTypes
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** REQ-CRD-02 모의 결제 충전. 실제 PostgreSQL에서 원장과 지갑을 직접 확인한다. */
class CreditPurchaseIntegrationTest : IntegrationTest() {

    @Autowired lateinit var credits: CreditService
    @Autowired lateinit var payments: FakePaymentGateway
    @Autowired lateinit var jsonMapper: JsonMapper

    @AfterEach
    fun resetPayments() = payments.reset()

    private fun userId(email: String): Long =
        requireNotNull(jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email))

    private fun purchase(session: Session, bundle: Any?, key: String? = "key-1"): MockHttpServletResponse =
        mockMvc.post("/api/credits/purchases") {
            cookie(session.accessCookie)
            key?.let { header("Idempotency-Key", it) }
            contentType = MediaType.APPLICATION_JSON
            content = """{"bundle":$bundle}"""
        }.andReturn().response

    private fun MockHttpServletResponse.json() = jsonMapper.readTree(contentAsString)

    private fun purchaseCount(userId: Long) =
        requireNotNull(jdbc.queryForObject("SELECT COUNT(*) FROM credit_ledger WHERE user_id = ? AND type = 'PURCHASE'", Int::class.java, userId))

    // ── [정상] 묶음 충전 ──────────────────────────────────────────────

    @ParameterizedTest(name = "{0}개 묶음")
    @ValueSource(ints = [5, 10, 30])
    fun `REQ-CRD-02 5, 10, 30개 묶음을 충전하면 잔액이 늘고 원장에 PURCHASE가 남는다`(bundle: Int) {
        val session = mockMvc.signupSession("buy$bundle@example.com")
        val id = userId("buy$bundle@example.com")

        val response = purchase(session, bundle)

        response.status shouldBe 200
        val body = response.json()
        body["status"].stringValue() shouldBe "APPROVED"
        body["bundle"].intValue() shouldBe bundle
        body["balance"].intValue() shouldBe 3 + bundle
        jdbc.walletBalance(id) shouldBe 3 + bundle
        jdbc.ledgerTypes(id) shouldBe listOf("GRANT", "PURCHASE")
        jdbc.ledgerSum(id) shouldBe 3 + bundle
        payments.calls() shouldBe 1
    }

    @Test
    fun `REQ-CRD-02 REQ-CRD-05 충전 내역은 원장 조회에 PURCHASE로 보인다`() {
        val session = mockMvc.signupSession("history@example.com")
        purchase(session, 10).status shouldBe 200

        val entries = jsonMapper.readTree(
            mockMvc.get("/api/credits/ledger") { cookie(session.accessCookie) }.andReturn().response.contentAsString,
        )["entries"]
        (0 until entries.size()).map { entries[it]["type"].stringValue() to entries[it]["amount"].intValue() } shouldContainExactly
            listOf("GRANT" to 3, "PURCHASE" to 10)
    }

    // ── [경계] 묶음 크기 ─────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["4", "31", "0", "-5", "1", "null"])
    fun `REQ-CRD-02 경계 5, 10, 30이 아닌 묶음은 400이고 원장과 결제 요청이 없다`(bundle: String) {
        val session = mockMvc.signupSession("bad@example.com")
        val id = userId("bad@example.com")

        val response = purchase(session, bundle)

        response.status shouldBe 400
        response.json()["code"].stringValue() shouldBe "VALIDATION_FAILED"
        jdbc.ledgerTypes(id) shouldBe listOf("GRANT")
        payments.calls() shouldBe 0
    }

    @Test
    fun `REQ-CRD-02 Idempotency-Key 헤더가 없거나 100자를 넘으면 400이고 결제 요청이 없다`() {
        val session = mockMvc.signupSession("nokey@example.com")

        purchase(session, 5, key = null).status shouldBe 400
        purchase(session, 5, key = "   ").status shouldBe 400
        purchase(session, 5, key = "k".repeat(101)).status shouldBe 400
        purchase(session, 5, key = "k".repeat(100)).status shouldBe 200
        payments.calls() shouldBe 1
    }

    @Test
    fun `REQ-CRD-02 로그인하지 않으면 401`() {
        mockMvc.post("/api/credits/purchases") {
            header("Idempotency-Key", "k")
            contentType = MediaType.APPLICATION_JSON
            content = """{"bundle":5}"""
        }.andExpect { status { isUnauthorized() } }
    }

    // ── [실패] 결제 실패 ─────────────────────────────────────────────

    @Test
    fun `REQ-CRD-02 결제가 거절되면 402 PAYMENT_DECLINED이고 원장과 잔액은 그대로다`() {
        val session = mockMvc.signupSession("declined@example.com")
        val id = userId("declined@example.com")
        payments.useScenario(FakePaymentScenario.DECLINE)

        val response = purchase(session, 10)

        response.status shouldBe 402
        response.json()["code"].stringValue() shouldBe "PAYMENT_DECLINED"
        jdbc.ledgerTypes(id) shouldBe listOf("GRANT")
        jdbc.walletBalance(id) shouldBe 3
    }

    @Test
    fun `REQ-CRD-02 결제 응답 시간이 초과되면 504 PAYMENT_TIMEOUT이고 원장과 잔액은 그대로다`() {
        val session = mockMvc.signupSession("timeout@example.com")
        val id = userId("timeout@example.com")
        payments.useScenario(FakePaymentScenario.TIMEOUT)

        val response = purchase(session, 10)

        response.status shouldBe 504
        response.json()["code"].stringValue() shouldBe "PAYMENT_TIMEOUT"
        jdbc.ledgerTypes(id) shouldBe listOf("GRANT")
        jdbc.walletBalance(id) shouldBe 3
    }

    @Test
    fun `REQ-CRD-02 거절된 결제를 같은 키로 다시 보내면 결제를 다시 요청하지 않고 같은 거절을 돌려준다`() {
        val session = mockMvc.signupSession("declined-again@example.com")
        payments.useScenario(FakePaymentScenario.DECLINE, times = 1)
        purchase(session, 10, key = "k-decline").status shouldBe 402

        val again = purchase(session, 10, key = "k-decline")

        again.status shouldBe 402
        again.json()["code"].stringValue() shouldBe "PAYMENT_DECLINED"
        payments.calls() shouldBe 1
        jdbc.walletBalance(userId("declined-again@example.com")) shouldBe 3
    }

    @Test
    fun `REQ-CRD-02 시간 초과된 결제는 같은 키로 다시 보내면 다시 결제하고 승인되면 한 번만 충전한다`() {
        val session = mockMvc.signupSession("retry@example.com")
        val id = userId("retry@example.com")
        payments.useScenario(FakePaymentScenario.TIMEOUT, times = 1)
        purchase(session, 5, key = "k-retry").status shouldBe 504

        val retried = purchase(session, 5, key = "k-retry")

        retried.status shouldBe 200
        payments.calls() shouldBe 2
        jdbc.walletBalance(id) shouldBe 8
        purchaseCount(id) shouldBe 1
    }

    // ── [실패] 멱등 키 재전송 ────────────────────────────────────────

    @Test
    fun `REQ-CRD-02 승인된 결제를 같은 키로 다시 보내면 같은 결과를 돌려주고 한 번만 충전한다`() {
        val session = mockMvc.signupSession("replay@example.com")
        val id = userId("replay@example.com")
        val first = purchase(session, 10, key = "k-replay").json()

        val second = purchase(session, 10, key = "k-replay")

        second.status shouldBe 200
        second.json()["purchaseId"].longValue() shouldBe first["purchaseId"].longValue()
        second.json()["balance"].intValue() shouldBe 13
        payments.calls() shouldBe 1
        purchaseCount(id) shouldBe 1
        jdbc.walletBalance(id) shouldBe 13
    }

    @Test
    fun `REQ-CRD-02 같은 키를 다른 묶음에 쓰면 409 DUPLICATE이고 충전하지 않는다`() {
        val session = mockMvc.signupSession("mismatch@example.com")
        purchase(session, 10, key = "k-same").status shouldBe 200

        val response = purchase(session, 30, key = "k-same")

        response.status shouldBe 409
        response.json()["code"].stringValue() shouldBe "DUPLICATE"
        jdbc.walletBalance(userId("mismatch@example.com")) shouldBe 13
    }

    @Test
    fun `REQ-CRD-02 다른 사용자가 같은 키를 써도 각자 충전된다`() {
        val a = mockMvc.signupSession("a@example.com")
        val b = mockMvc.signupSession("b@example.com")

        purchase(a, 5, key = "shared").status shouldBe 200
        purchase(b, 5, key = "shared").status shouldBe 200

        jdbc.walletBalance(userId("a@example.com")) shouldBe 8
        jdbc.walletBalance(userId("b@example.com")) shouldBe 8
    }

    @Test
    fun `REQ-CRD-02 같은 키로 동시에 2건이 와도 한 번만 결제하고 한 번만 충전한다`() {
        // 경합이 우연히 비켜 가지 않도록 여러 번 반복한다
        repeat(ROUNDS) { round ->
            val userId = jdbc.insertBareUser("race-$round@example.com")
            payments.reset()

            val results = concurrently(
                { credits.purchase(userId, "race-key", 10) },
                { credits.purchase(userId, "race-key", 10) },
            )

            results.distinct().size shouldBe 1 // 두 요청 모두 같은 결제 결과
            payments.calls() shouldBe 1
            purchaseCount(userId) shouldBe 1
            jdbc.walletBalance(userId) shouldBe 10
            jdbc.ledgerSum(userId) shouldBe 10
        }
    }

    @Test
    fun `REQ-CRD-02 서로 다른 키로 동시에 충전하면 둘 다 반영되고 잔액은 원장 합계와 같다`() {
        repeat(ROUNDS) { round ->
            val userId = jdbc.insertBareUser("both-$round@example.com")

            concurrently({ credits.purchase(userId, "k1", 5) }, { credits.purchase(userId, "k2", 10) })

            jdbc.walletBalance(userId) shouldBe 15
            jdbc.ledgerSum(userId) shouldBe 15
        }
    }

    private fun concurrently(vararg tasks: () -> Any): List<String> {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            val futures = tasks.map { task ->
                pool.submit(
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        try {
                            val result = task()
                            if (result is com.mockinterview.credit.application.PurchaseResult) "${result.purchaseId}:${result.balance}" else result.toString()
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

    private companion object {
        const val ROUNDS = 10
    }
}
