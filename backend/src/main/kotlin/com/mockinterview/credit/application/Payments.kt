package com.mockinterview.credit.application

/** 결제 대행사에 보내는 승인 요청. 금액 대신 묶음 크기를 보낸다(모의 결제, 실제 결제 연동은 기획서 3장 비목표) */
data class PaymentRequest(val userId: Long, val purchaseId: Long, val bundle: Int, val idempotencyKey: String)

sealed interface PaymentOutcome {
    data class Approved(val transactionId: String) : PaymentOutcome
    data class Declined(val reason: String) : PaymentOutcome
}

/** 결제 대행사가 제때 응답하지 않음. 결제 여부를 알 수 없으므로 충전하지 않고 같은 키로 다시 시도하게 한다 */
class PaymentTimeoutException(message: String) : RuntimeException(message)

/**
 * 결제 대행사 포트 (REQ-CRD-02). 구현은 credit.infra의 가짜 결제 대행사 하나뿐이다(운영에서도 항상 승인).
 * 시간 초과는 [PaymentTimeoutException]으로 알린다.
 */
fun interface PaymentGateway {
    fun approve(request: PaymentRequest): PaymentOutcome
}

/** 충전 결과. 같은 멱등 키로 다시 오면 처음 결과를 그대로 돌려준다([replayed] = true) */
data class PurchaseResult(
    val purchaseId: Long,
    val bundle: Int,
    /** 승인 직후 잔액 */
    val balance: Int,
    val replayed: Boolean,
)
