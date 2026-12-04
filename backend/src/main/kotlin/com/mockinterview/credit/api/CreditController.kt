package com.mockinterview.credit.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.application.LedgerEntryView
import com.mockinterview.credit.domain.LedgerType
import com.mockinterview.credit.domain.RefundReason
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class LedgerEntryResponse(
    val id: Long,
    val type: LedgerType,
    /** 증감량. 사용(USE)과 운영자 회수(ADMIN_REVOKE)는 음수 */
    val amount: Int,
    val interviewId: Long?,
    /** 환불 사유 (REFUND만) */
    val reason: RefundReason?,
    val createdAt: Instant,
    /** 운영자 지급(ADMIN_GRANT), 회수(ADMIN_REVOKE)의 사유. 그 밖에는 null */
    val note: String?,
) {
    companion object {
        fun of(entry: LedgerEntryView) = LedgerEntryResponse(
            id = entry.id, type = entry.type, amount = entry.amount,
            interviewId = entry.interviewId, reason = entry.reason, createdAt = entry.createdAt, note = entry.note,
        )
    }
}

data class CreditLedgerResponse(
    val balance: Int,
    /** 시간순(오래된 것부터) */
    val entries: List<LedgerEntryResponse>,
)

data class PurchaseRequest(
    @field:Schema(description = "충전 묶음 (5, 10, 30 중 하나, app.credit.purchase-bundles)")
    val bundle: Int?,
)

data class PurchaseResponse(
    val purchaseId: Long,
    val bundle: Int,
    @field:Schema(description = "결제 상태. 성공 응답은 항상 APPROVED", allowableValues = ["APPROVED"])
    val status: String,
    /** 충전 직후 잔액 */
    val balance: Int,
    /** 같은 Idempotency-Key로 다시 보낸 요청이라 처음 결과를 돌려준 것이면 true (충전 없음) */
    val replayed: Boolean,
)

@RestController
@RequestMapping("/api/credits")
class CreditController(private val credits: CreditService) {
    @Operation(summary = "이용권 잔액과 원장 내역 (REQ-CRD-05). 내역은 시간순")
    @GetMapping("/ledger")
    fun ledger(@AuthenticationPrincipal user: CurrentUser): CreditLedgerResponse =
        CreditLedgerResponse(
            balance = credits.balance(user.id),
            entries = credits.ledger(user.id).map(LedgerEntryResponse::of),
        )

    @Operation(
        summary = "모의 결제 충전 (REQ-CRD-02). 승인되면 이용권이 묶음만큼 늘고 원장에 PURCHASE가 남는다",
        description = "같은 Idempotency-Key로 다시 보내면 처음 결과를 돌려주고 다시 충전하지 않는다(시간 초과였던 요청만 다시 결제). " +
            "묶음이 5, 10, 30이 아니거나 키가 없으면 400, 거절 402 PAYMENT_DECLINED, 시간 초과 504 PAYMENT_TIMEOUT(원장 변화 없음), " +
            "같은 키를 다른 묶음에 쓰면 409 DUPLICATE",
    )
    @PostMapping("/purchases")
    fun purchase(
        @AuthenticationPrincipal user: CurrentUser,
        @Parameter(description = "재전송을 구별하는 키 (1–100자). 같은 결제를 다시 보낼 때는 같은 값을 쓴다", required = true)
        @RequestHeader(name = "Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestBody request: PurchaseRequest,
    ): PurchaseResponse {
        val result = credits.purchase(user.id, idempotencyKey, request.bundle)
        return PurchaseResponse(result.purchaseId, result.bundle, "APPROVED", result.balance, result.replayed)
    }
}
