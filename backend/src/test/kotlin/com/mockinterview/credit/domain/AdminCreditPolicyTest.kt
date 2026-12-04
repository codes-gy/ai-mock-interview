package com.mockinterview.credit.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** REQ-CRD-06, 07 운영자 부여와 회수의 입력 규칙 (순수 함수). 수량 1–100, 사유 필수(최대 200자) */
class AdminCreditPolicyTest {

    private val policy = AdminCreditPolicy(maxAmount = 100, maxReasonLength = 200)

    @ParameterizedTest
    @ValueSource(ints = [1, 100])
    fun `REQ-CRD-06 경계 수량 1과 100은 허용한다`(amount: Int) {
        policy.violation(amount, "사유").shouldBeNull()
    }

    @ParameterizedTest
    @ValueSource(ints = [0, 101, -1])
    fun `REQ-CRD-06 경계 수량 0, 101, 음수는 거부한다`(amount: Int) {
        policy.violation(amount, "사유").shouldNotBeNull()
    }

    @Test
    fun `REQ-CRD-06 수량이 없으면 거부한다`() {
        policy.violation(null, "사유").shouldNotBeNull()
    }

    @Test
    fun `REQ-CRD-06 사유가 비었거나 공백뿐이거나 200자를 넘으면 거부하고 200자는 허용한다`() {
        policy.violation(1, null).shouldNotBeNull()
        policy.violation(1, " \n ").shouldNotBeNull()
        policy.violation(1, "가".repeat(201)).shouldNotBeNull()
        policy.violation(1, "가".repeat(200)).shouldBeNull()
    }

    @Test
    fun `REQ-CRD-07 회수는 잔액 이하만 허용한다`() {
        AdminCreditAction.REVOKE.allows(balance = 3, amount = 3) shouldBe true
        AdminCreditAction.REVOKE.allows(balance = 3, amount = 4) shouldBe false
        AdminCreditAction.GRANT.allows(balance = 0, amount = 100) shouldBe true
    }

    @Test
    fun `REQ-CRD-06 REQ-CRD-07 부여는 양수, 회수는 음수로 원장에 기록한다`() {
        AdminCreditAction.GRANT.ledgerType shouldBe LedgerType.ADMIN_GRANT
        AdminCreditAction.GRANT.delta(5) shouldBe 5
        AdminCreditAction.REVOKE.ledgerType shouldBe LedgerType.ADMIN_REVOKE
        AdminCreditAction.REVOKE.delta(5) shouldBe -5
    }
}
