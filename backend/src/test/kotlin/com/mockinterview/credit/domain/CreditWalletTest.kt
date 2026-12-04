package com.mockinterview.credit.domain

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.Instant

class CreditWalletTest {
    private val now = Instant.parse("2026-12-05T00:00:00Z")

    @Test
    fun `REQ-CRD-03 잔액 1개면 1개를 쓸 수 있고 잔액 0개면 쓸 수 없다`() {
        CreditWallet(userId = 1, balance = 1, updatedAt = now).canAfford(1) shouldBe true
        CreditWallet(userId = 1, balance = 0, updatedAt = now).canAfford(1) shouldBe false
    }

    @Test
    fun `REQ-CRD-03 잔액을 음수로 만드는 증감은 거부하고 잔액을 바꾸지 않는다`() {
        val wallet = CreditWallet(userId = 1, balance = 0, updatedAt = now)

        shouldThrow<IllegalArgumentException> { wallet.apply(-1, now.plusSeconds(1)) }

        wallet.balance shouldBe 0
        wallet.updatedAt shouldBe now
    }

    @Test
    fun `REQ-CRD-03 잔액 1개에서 1개를 빼면 0이 되고 갱신 시각이 바뀐다`() {
        val wallet = CreditWallet(userId = 1, balance = 1, updatedAt = now)

        wallet.apply(-1, now.plusSeconds(1))

        wallet.balance shouldBe 0
        wallet.updatedAt shouldBe now.plusSeconds(1)
    }

    @Test
    fun `REQ-CRD-01 임의의 증감 순서에서 거부되지 않은 증감의 합이 잔액이고 잔액은 음수가 아니다`() = runBlocking {
        checkAll(Arb.list(Arb.int(-3..3), 0..50)) { deltas ->
            val wallet = CreditWallet(userId = 1, balance = 0, updatedAt = now)
            var applied = 0
            for (delta in deltas) {
                val accepted = runCatching { wallet.apply(delta, now) }.isSuccess
                accepted shouldBe (applied + delta >= 0)
                if (accepted) applied += delta
                wallet.balance shouldBe applied
                wallet.balance shouldBeGreaterThanOrEqual 0
            }
        }
        Unit
    }

    @Test
    fun `REQ-CRD-04 멱등 키는 면접마다 차감과 환불이 서로 다르다`() {
        LedgerKeys.interviewUse(42) shouldBe "interview-use:42"
        LedgerKeys.interviewRefund(42) shouldBe "interview-refund:42"
        LedgerKeys.signupGrant(7) shouldBe "signup-grant:7"
    }
}
