package com.mockinterview.credit.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.application.LedgerEntryView
import com.mockinterview.credit.domain.LedgerType
import com.mockinterview.credit.domain.RefundReason
import io.swagger.v3.oas.annotations.Operation
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Instant

data class LedgerEntryResponse(
    val id: Long,
    val type: LedgerType,
    /** 증감량. 사용(USE)은 음수 */
    val amount: Int,
    val interviewId: Long?,
    /** 환불 사유 (REFUND만) */
    val reason: RefundReason?,
    val createdAt: Instant,
) {
    companion object {
        fun of(entry: LedgerEntryView) = LedgerEntryResponse(
            id = entry.id, type = entry.type, amount = entry.amount,
            interviewId = entry.interviewId, reason = entry.reason, createdAt = entry.createdAt,
        )
    }
}

data class CreditLedgerResponse(
    val balance: Int,
    /** 시간순(오래된 것부터) */
    val entries: List<LedgerEntryResponse>,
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
}
