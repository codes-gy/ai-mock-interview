package com.mockinterview.credit.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.credit.domain.LedgerType
import com.mockinterview.credit.domain.RefundReason
import com.mockinterview.support.CreditSupport.insertBareUser
import com.mockinterview.support.CreditSupport.ledgerSum
import com.mockinterview.support.CreditSupport.ledgerTypes
import com.mockinterview.support.CreditSupport.refundCount
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** 실제 PostgreSQL에서 차감, 환불, 지급과 동시성을 검증한다 (ADR-006). */
class CreditServiceIntegrationTest : IntegrationTest() {

    @Autowired lateinit var credits: CreditService

    private fun userWithBalance(balance: Int, email: String = "credit-${System.nanoTime()}@example.com"): Long {
        val userId = jdbc.insertBareUser(email)
        credits.grantSignup(userId) // 3개
        // 잔액을 맞추기 위해 다른 면접으로 미리 차감한다 (원장을 거쳐야 불변식이 유지된다)
        repeat(3 - balance) { credits.deductForInterview(userId, interviewId = 900_000L + userId * 10 + it) }
        check(credits.balance(userId) == balance)
        return userId
    }

    // ── REQ-CRD-03 차감 ───────────────────────────────────────────────

    @Test
    fun `REQ-CRD-03 면접 시작 시 이용권 1개를 차감하고 원장에 USE를 기록한다`() {
        val userId = userWithBalance(3)

        credits.deductForInterview(userId, interviewId = 1) shouldBe DeductionResult.DEDUCTED

        credits.balance(userId) shouldBe 2
        val use = credits.ledger(userId).last()
        use.type shouldBe LedgerType.USE
        use.amount shouldBe -1
        use.interviewId shouldBe 1
    }

    @Test
    fun `REQ-CRD-03 잔액 1개에서 차감하면 성공하고 잔액은 0이 된다`() {
        val userId = userWithBalance(1)

        credits.deductForInterview(userId, interviewId = 1) shouldBe DeductionResult.DEDUCTED

        credits.balance(userId) shouldBe 0
        jdbc.walletBalance(userId) shouldBe jdbc.ledgerSum(userId)
    }

    @Test
    fun `REQ-CRD-03 잔액 0개에서 차감하면 CREDIT_INSUFFICIENT로 거부하고 원장은 그대로다`() {
        val userId = userWithBalance(0)
        val before = jdbc.ledgerTypes(userId)

        val e = shouldThrow<BusinessException> { credits.deductForInterview(userId, interviewId = 1) }

        e.code shouldBe ErrorCode.CREDIT_INSUFFICIENT
        credits.balance(userId) shouldBe 0
        jdbc.ledgerTypes(userId) shouldBe before
    }

    @Test
    fun `REQ-CRD-03 지갑이 없는 사용자는 잔액 0으로 보고 차감을 거부한다`() {
        val userId = jdbc.insertBareUser("no-wallet@example.com")

        credits.balance(userId) shouldBe 0
        shouldThrow<BusinessException> { credits.deductForInterview(userId, interviewId = 1) }
            .code shouldBe ErrorCode.CREDIT_INSUFFICIENT
    }

    @Test
    fun `REQ-CRD-03 같은 면접으로 다시 차감을 요청해도 한 번만 차감한다`() {
        val userId = userWithBalance(3)

        credits.deductForInterview(userId, interviewId = 7) shouldBe DeductionResult.DEDUCTED
        credits.deductForInterview(userId, interviewId = 7) shouldBe DeductionResult.ALREADY_DEDUCTED

        credits.balance(userId) shouldBe 2
    }

    @Test
    fun `REQ-CRD-03 잔액 1개에서 동시에 면접 시작 2건을 요청하면 정확히 1건만 성공하고 1건은 402다`() {
        // 경합이 우연히 비켜 가지 않도록 여러 번 반복한다. 행 잠금이 없으면 한 번은 둘 다 성공한다 (FI-1)
        repeat(ROUNDS) { round ->
            val userId = userWithBalance(1, "race-$round@example.com")

            val outcomes = concurrently(
                { credits.deductForInterview(userId, interviewId = 10_000L + round * 2) },
                { credits.deductForInterview(userId, interviewId = 10_000L + round * 2 + 1) },
            )

            outcomes.count { it == "DEDUCTED" } shouldBe 1
            outcomes.count { it == ErrorCode.CREDIT_INSUFFICIENT.name } shouldBe 1
            credits.balance(userId) shouldBe 0
            jdbc.walletBalance(userId) shouldBe jdbc.ledgerSum(userId)
        }
    }

    // ── REQ-CRD-04 환불 ───────────────────────────────────────────────

    @Test
    fun `REQ-CRD-04 시스템 원인으로 실패한 면접은 차감한 1개를 환불한다`() {
        val userId = userWithBalance(3)
        credits.deductForInterview(userId, interviewId = 5)

        credits.refundForInterview(userId, interviewId = 5, reason = RefundReason.SYSTEM_FAILURE) shouldBe RefundResult.REFUNDED

        credits.balance(userId) shouldBe 3
        val refund = credits.ledger(userId).last()
        refund.type shouldBe LedgerType.REFUND
        refund.amount shouldBe 1
        refund.interviewId shouldBe 5
        refund.reason shouldBe RefundReason.SYSTEM_FAILURE
    }

    @Test
    fun `REQ-CRD-04 같은 면접에 환불은 최대 1회다`() {
        val userId = userWithBalance(3)
        credits.deductForInterview(userId, interviewId = 5)

        credits.refundForInterview(userId, 5, RefundReason.SYSTEM_FAILURE) shouldBe RefundResult.REFUNDED
        credits.refundForInterview(userId, 5, RefundReason.SYSTEM_FAILURE) shouldBe RefundResult.ALREADY_REFUNDED
        credits.refundForInterview(userId, 5, RefundReason.EXPIRED_WITHOUT_ANSWER) shouldBe RefundResult.ALREADY_REFUNDED

        credits.balance(userId) shouldBe 3
        jdbc.refundCount(5) shouldBe 1
    }

    @Test
    fun `REQ-CRD-04 차감하지 않은 면접이나 다른 사용자의 면접은 환불하지 않는다`() {
        val owner = userWithBalance(3, "owner@example.com")
        val other = userWithBalance(3, "other@example.com")
        credits.deductForInterview(owner, interviewId = 5)

        credits.refundForInterview(owner, 6, RefundReason.SYSTEM_FAILURE) shouldBe RefundResult.NOT_DEDUCTED
        credits.refundForInterview(other, 5, RefundReason.SYSTEM_FAILURE) shouldBe RefundResult.NOT_DEDUCTED

        credits.balance(owner) shouldBe 2
        credits.balance(other) shouldBe 3
        jdbc.refundCount(5) shouldBe 0
    }

    @Test
    fun `REQ-CRD-04 같은 면접에 환불 2건이 동시에 와도 1건만 반영된다`() {
        repeat(ROUNDS) { round ->
            val userId = userWithBalance(3, "refund-race-$round@example.com")
            val interviewId = 20_000L + round
            credits.deductForInterview(userId, interviewId)

            val outcomes = concurrently(
                { credits.refundForInterview(userId, interviewId, RefundReason.SYSTEM_FAILURE) },
                { credits.refundForInterview(userId, interviewId, RefundReason.SYSTEM_FAILURE) },
            )

            outcomes.sorted() shouldContainExactly listOf("ALREADY_REFUNDED", "REFUNDED")
            credits.balance(userId) shouldBe 3
            jdbc.refundCount(interviewId) shouldBe 1
            jdbc.walletBalance(userId) shouldBe jdbc.ledgerSum(userId)
        }
    }

    // ── 가입 지급, REQ-CRD-05 ─────────────────────────────────────────

    @Test
    fun `REQ-AUTH-01 가입 지급은 사용자당 한 번만 기록된다`() {
        val userId = jdbc.insertBareUser("grant@example.com")

        credits.grantSignup(userId)
        credits.grantSignup(userId)

        credits.balance(userId) shouldBe 3
        jdbc.ledgerTypes(userId) shouldBe listOf("GRANT")
    }

    @Test
    fun `REQ-CRD-05 원장 내역은 시간순이다`() {
        val userId = jdbc.insertBareUser("history@example.com")
        credits.grantSignup(userId)
        clock.advance(Duration.ofMinutes(1))
        credits.deductForInterview(userId, 1)
        clock.advance(Duration.ofMinutes(1))
        credits.refundForInterview(userId, 1, RefundReason.SYSTEM_FAILURE)

        val entries = credits.ledger(userId)

        entries.map { it.type } shouldBe listOf(LedgerType.GRANT, LedgerType.USE, LedgerType.REFUND)
        entries.map { it.createdAt } shouldBe entries.map { it.createdAt }.sorted()
        entries.first().createdAt shouldBe DEFAULT_NOW
    }

    /** 두 작업을 동시에 시작해 각각의 결과(성공 시 반환값 이름, 실패 시 오류 코드)를 돌려준다. */
    private fun concurrently(vararg tasks: () -> Enum<*>): List<String> {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            val futures = tasks.map { task ->
                pool.submit(
                    Callable {
                        barrier.await(10, TimeUnit.SECONDS)
                        try {
                            task().name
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

    companion object {
        private const val ROUNDS = 10
    }
}
