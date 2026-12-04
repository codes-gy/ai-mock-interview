package com.mockinterview.admin.api

import com.mockinterview.admin.application.AdminCreditService
import com.mockinterview.admin.application.AdminCreditUserView
import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.credit.application.AdminAdjustmentView
import com.mockinterview.credit.domain.AdminCreditAction
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class AdminCreditAdjustmentRequest(
    val email: String?,
    @field:Schema(description = "GRANT(부여) 또는 REVOKE(회수)", allowableValues = ["GRANT", "REVOKE"])
    val action: String?,
    @field:Schema(description = "수량 (1–100, app.credit.admin-adjust-max)")
    val amount: Int?,
    @field:Schema(description = "사유 (필수, 200자 이하). 개인정보는 가려서 저장한다")
    val reason: String?,
)

data class AdminCreditAdjustmentResponse(
    val ledgerEntryId: Long,
    val userId: Long,
    val action: AdminCreditAction,
    val amount: Int,
    /** 처리 뒤 잔액 */
    val balance: Int,
    /** 같은 Idempotency-Key로 다시 보낸 요청이라 다시 반영하지 않았으면 true */
    val replayed: Boolean,
)

@RestController
class AdminCreditController(private val service: AdminCreditService) {

    @Operation(summary = "이메일로 사용자의 이용권 잔액 조회 (Issue #83). 운영자만, 없는 이메일 404")
    @GetMapping("/api/admin/credits/users")
    fun lookup(@RequestParam(required = false) email: String?): AdminCreditUserView = service.lookup(email)

    @Operation(
        summary = "이용권 부여, 회수 (REQ-CRD-06, 07). 원장에 운영자 지급(ADMIN_GRANT) 또는 회수(ADMIN_REVOKE)를 추가한다",
        description = "운영자만(403). 없는 이메일 404, 수량이 1–100이 아니거나 사유, 멱등 키가 없으면 400, 잔액보다 많이 회수하면 409 INVALID_STATE(원장 변화 없음). " +
            "같은 Idempotency-Key로 다시 보내면 다시 반영하지 않고(replayed), 같은 키를 다른 내용에 쓰면 409 DUPLICATE",
    )
    @PostMapping("/api/admin/credits/adjustments")
    fun adjust(
        @AuthenticationPrincipal admin: CurrentUser,
        @Parameter(description = "재전송을 구별하는 키 (1–60자 권장). 같은 처리를 다시 보낼 때는 같은 값을 쓴다", required = true)
        @RequestHeader(name = "Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestBody request: AdminCreditAdjustmentRequest,
    ): AdminCreditAdjustmentResponse {
        val r = service.adjust(admin, request.email, request.action, request.amount, request.reason, idempotencyKey)
        return AdminCreditAdjustmentResponse(r.ledgerEntryId, r.userId, r.action, r.amount, r.balance, r.replayed)
    }

    @Operation(summary = "운영자 부여, 회수 최근 내역 (최신순). 사용자는 번호로만 보이고 탈퇴했으면 비어 있다")
    @GetMapping("/api/admin/credits/adjustments")
    fun recent(@RequestParam(defaultValue = "20") limit: Int): List<AdminAdjustmentView> = service.recent(limit)
}
