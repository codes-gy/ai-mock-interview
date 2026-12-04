package com.mockinterview.admin.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.UserDirectory
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.credit.application.AdminAdjustmentResult
import com.mockinterview.credit.application.AdminAdjustmentView
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.domain.AdminCreditAction
import com.mockinterview.privacy.application.PiiMaskingService
import org.springframework.stereotype.Service

/** 이메일로 찾은 사용자의 이용권 (운영자 화면). 이메일은 되돌려 주지 않는다 */
data class AdminCreditUserView(val userId: Long, val demo: Boolean, val balance: Int)

/**
 * 운영자의 이용권 부여와 회수 (Issue #83, REQ-CRD-06, 07). 권한(ADMIN)은 보안 설정이 `/api/admin` 아래 경로에서 확인한다.
 * 이메일로 사용자를 찾고, 운영자가 쓴 사유의 개인정보를 가린 뒤 이용권 모듈에 맡긴다. 잔액 확인과 원장 기록은 이용권 모듈이 한다.
 */
@Service
class AdminCreditService(
    private val users: UserDirectory,
    private val credits: CreditService,
    private val masking: PiiMaskingService,
) {
    fun lookup(email: String?): AdminCreditUserView {
        val user = find(email)
        return AdminCreditUserView(user.id, user.isDemo, credits.balance(user.id))
    }

    fun adjust(
        admin: CurrentUser, email: String?, action: String?, amount: Int?, reason: String?, idempotencyKey: String?,
    ): AdminAdjustmentResult {
        val kind = AdminCreditAction.entries.firstOrNull { it.name == action }
            ?: throw BusinessException(ErrorCode.VALIDATION_FAILED, "action은 GRANT 또는 REVOKE입니다")
        val user = find(email)
        val note = reason?.takeIf { it.isNotBlank() }?.let { masking.mask(it.trim()) } ?: reason
        return credits.adjustByAdmin(user.id, admin.id, kind, amount, note, idempotencyKey)
    }

    fun recent(limit: Int): List<AdminAdjustmentView> = credits.recentAdminAdjustments(limit.coerceIn(1, MAX_RECENT))

    private fun find(email: String?) =
        email?.takeIf { it.isNotBlank() }?.let(users::findByEmail)
            ?: if (email.isNullOrBlank()) throw BusinessException(ErrorCode.VALIDATION_FAILED, "이메일을 입력해 주세요")
            else throw BusinessException(ErrorCode.NOT_FOUND, "해당 이메일의 사용자가 없습니다")

    companion object {
        const val MAX_RECENT = 100
    }
}
