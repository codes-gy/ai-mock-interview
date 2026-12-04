package com.mockinterview.credit.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.credit.domain.RefundReason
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
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.constant
import io.kotest.property.arbitrary.enum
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
 * 임의의 지급, 차감, 환불 순서를 실행한 뒤 매 단계에서 확인한다.
 * - 지갑 잔액 = 원장 합계
 * - 잔액은 음수가 아니다
 * - 면접당 환불은 최대 1회
 * - 결과가 단순 모델(차감한 면접 집합, 환불한 면접 집합)과 같다
 */
class CreditLedgerPropertyIntegrationTest : IntegrationTest() {

    @Autowired lateinit var credits: CreditService

    private sealed interface Op {
        data object Grant : Op
        data class Deduct(val interviewId: Long) : Op
        data class Refund(val interviewId: Long, val reason: RefundReason) : Op
    }

    // 면접 ID를 좁은 범위에서 뽑아 같은 면접의 재차감, 중복 환불, 차감 없는 환불이 자주 나오게 한다
    private val interviewIds = Arb.long(1L..6L)
    private val ops: Arb<Op> = Arb.choice(
        Arb.constant(Op.Grant),
        interviewIds.map { Op.Deduct(it) },
        interviewIds.map { Op.Deduct(it) },
        Arb.bind(interviewIds, Arb.enum<RefundReason>()) { id, reason -> Op.Refund(id, reason) },
    )

    @Test
    fun `REQ-CRD-01 임의의 지급, 차감, 환불 순서에서 잔액은 원장 합계와 같고 음수가 되지 않는다`() = runBlocking {
        var run = 0
        checkAll(PropTestConfig(iterations = 40, seed = null), Arb.list(ops, 0..25)) { sequence ->
            run++
            val userId = jdbc.insertBareUser("prop-$run@example.com")
            // 면접 ID가 실행마다 겹치지 않게 사용자별로 띄운다
            val base = userId * 1_000
            var granted = false
            val deducted = mutableSetOf<Long>()
            val refunded = mutableSetOf<Long>()

            for (op in sequence) {
                clock.advance(Duration.ofSeconds(1))
                when (op) {
                    Op.Grant -> {
                        credits.grantSignup(userId)
                        granted = true
                    }
                    is Op.Deduct -> {
                        val expectedBalance = (if (granted) 3 else 0) - deducted.size + refunded.size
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
                }

                val balance = credits.balance(userId)
                balance shouldBeGreaterThanOrEqual 0
                balance shouldBe jdbc.ledgerSum(userId)
                (jdbc.walletBalance(userId) ?: 0) shouldBe balance
                balance shouldBe (if (granted) 3 else 0) - deducted.size + refunded.size
            }
            credits.ledger(userId).groupingBy { it.interviewId to it.type }.eachCount().values.forEach { it shouldBeLessThanOrEqual 1 }
        }
        Unit
    }
}
