package com.mockinterview.credit.domain

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.Instant

class CreditPurchaseTest {

    private val bundles = listOf(5, 10, 30)
    private val now = Instant.parse("2026-12-05T00:00:00Z")

    @ParameterizedTest(name = "{0}개는 허용 {1}")
    @CsvSource("4,false", "5,true", "10,true", "30,true", "31,false", "0,false", "-5,false", "6,false", "29,false")
    fun `REQ-CRD-02 경계 충전 묶음은 5, 10, 30개만 허용한다`(bundle: Int, allowed: Boolean) {
        (PurchasePolicy.bundleViolation(bundle, bundles) == null) shouldBe allowed
    }

    @Test
    fun `REQ-CRD-02 허용하지 않는 묶음의 안내에는 허용 묶음이 들어 있다`() {
        PurchasePolicy.bundleViolation(7, bundles)!! shouldContain "5, 10, 30"
    }

    @Test
    fun `REQ-CRD-02 승인과 거절은 최종 결과이고 시간 초과만 같은 키로 다시 결제할 수 있다`() {
        CreditPurchase(1L, "k", 5, now).apply { approve("tx-1", 8, now) }.canRetry shouldBe false
        CreditPurchase(1L, "k", 5, now).apply { decline(now) }.canRetry shouldBe false
        CreditPurchase(1L, "k", 5, now).apply { timeOut(now) }.canRetry shouldBe true
    }

    @Test
    fun `REQ-CRD-02 시간 초과 뒤 다시 결제해 승인되면 승인 상태와 잔액이 남는다`() {
        val purchase = CreditPurchase(1L, "k", 10, now).apply { timeOut(now) }

        purchase.approve("tx-2", 13, now.plusSeconds(5))

        purchase.status shouldBe PurchaseStatus.APPROVED
        purchase.balanceAfter shouldBe 13
        purchase.pgTransactionId shouldBe "tx-2"
        purchase.updatedAt shouldBe now.plusSeconds(5)
    }

    @Test
    fun `REQ-CRD-02 최종 결과가 난 결제의 상태는 바꿀 수 없다`() {
        val approved = CreditPurchase(1L, "k", 5, now).apply { approve("tx", 8, now) }
        runCatching { approved.decline(now) }.isFailure shouldBe true
        val declined = CreditPurchase(1L, "k", 5, now).apply { decline(now) }
        runCatching { declined.approve("tx", 8, now) }.isFailure shouldBe true
    }

    @Test
    fun `REQ-CRD-02 충전 원장의 멱등 키는 결제 건마다 하나다`() {
        LedgerKeys.purchase(42L) shouldBe "purchase:42"
    }
}
