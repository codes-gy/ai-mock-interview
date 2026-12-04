package com.mockinterview.credit.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.credit.domain.AdminCreditAction
import com.mockinterview.credit.domain.LedgerType
import com.mockinterview.credit.domain.RefundReason
import com.mockinterview.credit.infra.FakePaymentGateway
import com.mockinterview.credit.infra.FakePaymentScenario
import com.mockinterview.support.CreditSupport.insertBareUser
import com.mockinterview.support.CreditSupport.ledgerSum
import com.mockinterview.support.CreditSupport.walletBalance
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.bind
import io.kotest.property.arbitrary.boolean
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.enum
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.long
import io.kotest.property.arbitrary.map
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration

/**
 * REQ-CRD-01 원장 불변식 (속성 기반, 실제 PostgreSQL).
 * 임의의 지급, 차감, 환불, 충전(승인, 거절, 같은 키 재전송), 운영자 부여와 회수(REQ-CRD-06, 07, 같은 키 재전송 포함) 순서를
 * 실행한 뒤 매 단계에서 확인한다.
 * - 지갑 잔액 = 원장 합계
 * - 잔액은 음수가 아니다
 * - 면접당 환불은 최대 1회
 * - 결과가 단순 모델(차감한 면접 집합, 환불한 면접 집합)과 같다
 */
class CreditLedgerPropertyIntegrationTest : IntegrationTest() {

    @Autowired lateinit var credits: CreditService
    @Autowired lateinit var payments: FakePaymentGateway

    private sealed interface Op {
        data object Grant : Op
        data class Deduct(val interviewId: Long) : Op
        data class Refund(val interviewId: Long, val reason: RefundReason) : Op

        /** 모의 결제 충전 (REQ-CRD-02). 키를 좁은 범위에서 뽑아 같은 키 재전송이 자주 나오게 한다. 묶음은 키로 정한다 */
        data class Purchase(val key: Int, val approved: Boolean) : Op {
            val bundle get() = listOf(5, 10, 30)[key % 3]
        }

        /** 운영자 부여, 회수. 키를 좁은 범위에서 뽑아 같은 키 재전송이 나오게 한다. 키마다 동작과 수량이 정해진다 */
        data class Admin(val key: Int) : Op {
            val action get() = if (key % 2 == 0) AdminCreditAction.GRANT else AdminCreditAction.REVOKE
            val amount get() = key % 4 + 1
        }
    }

    // 면접 ID를 좁은 범위에서 뽑아 같은 면접의 재차감, 중복 환불, 차감 없는 환불이 자주 나오게 한다
    private val interviewIds = Arb.long(1L..6L)
    private val ops: Arb<Op> = Arb.choice(
        Arb.constant(Op.Grant),
        interviewIds.map { Op.Deduct(it) },
        interviewIds.map { Op.Deduct(it) },
        Arb.bind(interviewIds, Arb.enum<RefundReason>()) { id, reason -> Op.Refund(id, reason) },
        Arb.bind(Arb.int(1..4), Arb.boolean()) { key, approved -> Op.Purchase(key, approved) },
        Arb.int(1..8).map { Op.Admin(it) },
    )

    @Test
    fun `REQ-CRD-01 REQ-CRD-02 REQ-CRD-06 REQ-CRD-07 임의의 지급, 차감, 환불, 충전, 운영자 부여와 회수 순서에서 잔액은 원장 합계와 같고 음수가 되지 않는다`() = runBlocking {
        var run = 0
        checkAll(PropTestConfig(iterations = 40, seed = null), Arb.list(ops, 0..25)) { sequence ->
            run++
            val userId = jdbc.insertBareUser("prop-$run@example.com")
            // 면접 ID가 실행마다 겹치지 않게 사용자별로 띄운다
            val base = userId * 1_000
            var granted = false
            val deducted = mutableSetOf<Long>()
            val refunded = mutableSetOf<Long>()
            // 키별 최종 결과 (승인이면 묶음 크기, 거절이면 0)
            val purchases = mutableMapOf<Int, Int>()
            // 운영자 처리 키별 반영된 증감 (거부된 회수는 기록하지 않는다)
            val adminApplied = mutableMapOf<Int, Int>()
            fun expected() = (if (granted) 3 else 0) - deducted.size + refunded.size + purchases.values.sum() + adminApplied.values.sum()

            for (op in sequence) {
                clock.advance(Duration.ofSeconds(1))
                when (op) {
                    Op.Grant -> {
                        credits.grantSignup(userId)
                        granted = true
                    }
                    is Op.Deduct -> {
                        val expectedBalance = expected()
                        val alreadyDeducted = op.interviewId in deducted
                        try {
                            val result = credits.deductForInterview(userId, base + op.interviewId)
                            result shouldBe if (alreadyDeducted) DeductionResult.ALREADY_DEDUCTED else DeductionResult.DEDUCTED
                            deducted += op.interviewId
                        } catch (e: BusinessException) {
                            e.code shouldBe ErrorCode.CREDIT_INSUFFICIENT
                            alreadyDeducted shouldBe false
                            expectedBalance shouldBe 0
                        }
                    }
                    is Op.Refund -> {
                        val result = credits.refundForInterview(userId, base + op.interviewId, op.reason)
                        result shouldBe when (op.interviewId) {
                            in refunded -> RefundResult.ALREADY_REFUNDED
                            in deducted -> RefundResult.REFUNDED
                            else -> RefundResult.NOT_DEDUCTED
                        }
                        if (result == RefundResult.REFUNDED) refunded += op.interviewId
                    }
                    is Op.Purchase -> {
                        if (!op.approved) payments.useScenario(FakePaymentScenario.DECLINE, times = 1)
                        val previous = purchases[op.key]
                        try {
                            credits.purchase(userId, "key-${op.key}", op.bundle)
                            // 처음이면 승인, 이미 승인된 키면 같은 결과(충전 없음)
                            (previous ?: op.bundle) shouldBe op.bundle
                            if (previous == null) {
                                op.approved shouldBe true
                                purchases[op.key] = op.bundle
                            }
                        } catch (e: BusinessException) {
                            e.code shouldBe ErrorCode.PAYMENT_DECLINED
                            if (previous == null) {
                                op.approved shouldBe false
                                purchases[op.key] = 0
                            } else {
                                previous shouldBe 0
                            }
                        } finally {
                            payments.reset()
                        }
                    }
                    is Op.Admin -> {
                        val before = expected()
                        val replay = op.key in adminApplied
                        try {
                            val result = credits.adjustByAdmin(userId, ADMIN_ID, op.action, op.amount, "사유", "admin-$userId-${op.key}")
                            result.replayed shouldBe replay
                            if (!replay) adminApplied[op.key] = op.action.delta(op.amount)
                        } catch (e: BusinessException) {
                            // 잔액보다 많이 회수하려 했다. 원장은 그대로다
                            e.code shouldBe ErrorCode.INVALID_STATE
                            replay shouldBe false
                            op.action shouldBe AdminCreditAction.REVOKE
                            (op.amount > before) shouldBe true
                        }
                    }
                }

                val balance = credits.balance(userId)
                balance shouldBeGreaterThanOrEqual 0
                balance shouldBe jdbc.ledgerSum(userId)
                (jdbc.walletBalance(userId) ?: 0) shouldBe balance
                balance shouldBe expected()
            }
            credits.ledger(userId).filter { it.interviewId != null }
                .groupingBy { it.interviewId to it.type }.eachCount().values.forEach { it shouldBeLessThanOrEqual 1 }
            credits.ledger(userId).count { it.type == LedgerType.PURCHASE } shouldBe purchases.values.count { it > 0 }
            credits.ledger(userId).count { it.type == LedgerType.ADMIN_GRANT || it.type == LedgerType.ADMIN_REVOKE } shouldBe adminApplied.size
        }
        Unit
    }

    private companion object {
        /** 처리한 운영자 번호. 원장은 운영자 사용자 행을 참조하지 않으므로(탈퇴해도 남김) 임의의 번호를 쓴다 */
        const val ADMIN_ID = 999_999L
    }
}
