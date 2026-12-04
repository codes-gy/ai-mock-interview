package com.mockinterview.credit.infra

import com.mockinterview.credit.application.PaymentGateway
import com.mockinterview.credit.application.PaymentOutcome
import com.mockinterview.credit.application.PaymentRequest
import com.mockinterview.credit.application.PaymentTimeoutException
import org.springframework.stereotype.Component
import java.util.concurrent.atomic.AtomicInteger

/** 가짜 결제 대행사 시나리오. 운영은 항상 [APPROVE]다 */
enum class FakePaymentScenario(val key: String) {
    APPROVE("approve"),
    DECLINE("decline"),
    TIMEOUT("timeout"),
    ;

    companion object {
        fun of(key: String): FakePaymentScenario =
            entries.firstOrNull { it.key == key.trim().lowercase() }
                ?: throw IllegalArgumentException("알 수 없는 결제 시나리오: $key (가능한 값: ${entries.joinToString { it.key }})")
    }
}

/**
 * 모의 결제 대행사 (REQ-CRD-02). 실제 결제 연동은 범위 밖이므로(기획서 3장) 이 구현이 유일하다.
 * 기본은 승인이고, 통합 테스트는 이 빈을 주입받아 [useScenario]로, E2E는
 * `PUT /api/test-support/payment/scenario`(`PAYMENT_FAKE_CONTROL_ENABLED=true`일 때만)로 거절과 시간 초과를 만든다.
 * 시간 초과는 실제로 기다리지 않고 바로 [PaymentTimeoutException]을 던진다.
 * `times`를 주면 그 횟수만큼 쓴 뒤 승인으로 돌아간다.
 */
@Component
class FakePaymentGateway : PaymentGateway {

    private var scenario = FakePaymentScenario.APPROVE
    private var remaining: Int? = null
    private val calls = AtomicInteger()

    @Synchronized
    fun useScenario(scenario: FakePaymentScenario, times: Int? = null) {
        require(times == null || times > 0) { "times는 1 이상이어야 합니다" }
        this.scenario = scenario
        this.remaining = times
    }

    /** 승인으로 되돌리고 호출 횟수를 비운다 */
    @Synchronized
    fun reset() {
        scenario = FakePaymentScenario.APPROVE
        remaining = null
        calls.set(0)
    }

    @Synchronized
    fun currentScenario(): FakePaymentScenario = scenario

    /** 승인 요청을 받은 횟수 (같은 키 재전송이 결제를 다시 부르지 않는지 확인용) */
    fun calls(): Int = calls.get()

    override fun approve(request: PaymentRequest): PaymentOutcome {
        calls.incrementAndGet()
        return when (consume()) {
            FakePaymentScenario.APPROVE -> PaymentOutcome.Approved("fake-pg-${request.purchaseId}")
            FakePaymentScenario.DECLINE -> PaymentOutcome.Declined("가짜 결제 대행사: 거절 시나리오")
            FakePaymentScenario.TIMEOUT -> throw PaymentTimeoutException("가짜 결제 대행사: 시간 초과 시나리오")
        }
    }

    @Synchronized
    private fun consume(): FakePaymentScenario {
        val active = scenario
        remaining?.let {
            if (it <= 1) {
                scenario = FakePaymentScenario.APPROVE
                remaining = null
            } else {
                remaining = it - 1
            }
        }
        return active
    }
}
