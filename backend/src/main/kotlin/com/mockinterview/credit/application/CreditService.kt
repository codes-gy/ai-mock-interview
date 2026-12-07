package com.mockinterview.credit.application

import org.springframework.context.ApplicationEventPublisher
import com.mockinterview.common.events.UserNotice
import com.mockinterview.common.events.NoticeKind
import com.mockinterview.auth.application.CreditBalanceReader
import com.mockinterview.auth.application.UserRegistered
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.credit.domain.AdminCreditAction
import com.mockinterview.credit.domain.AdminCreditPolicy
import com.mockinterview.credit.domain.CreditPurchase
import com.mockinterview.credit.domain.CreditWallet
import com.mockinterview.credit.domain.LedgerKeys
import com.mockinterview.credit.domain.LedgerType
import com.mockinterview.credit.domain.PurchasePolicy
import com.mockinterview.credit.domain.PurchaseStatus
import com.mockinterview.credit.domain.RefundReason
import com.mockinterview.credit.infra.CreditLedgerRepository
import com.mockinterview.credit.infra.CreditPurchaseRepository
import com.mockinterview.credit.infra.CreditWalletRepository
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotEmpty
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.validation.annotation.Validated
import java.time.Clock
import java.time.Instant

/** 이용권 정책 값 (기획서 7장). application.yml의 app.credit 한 곳에서 관리한다. */
@Validated
@ConfigurationProperties("app.credit")
data class CreditProperties(
    /** 가입 시 무료 이용권 */
    @field:Min(0) val signupGrant: Int = 3,
    /** 면접 1회 차감 */
    @field:Min(1) val interviewCost: Int = 1,
    /** 모의 결제 충전 묶음 (기획서 7장: 5, 10, 30개) */
    @field:NotEmpty val purchaseBundles: List<Int> = listOf(5, 10, 30),
    /** 운영자 부여, 회수 1회 최대 수량 (REQ-CRD-06, 07) */
    @field:Min(1) val adminAdjustMax: Int = 100,
    /** 운영자 처리 사유 최대 길이 */
    @field:Min(1) val adminReasonMaxLength: Int = 200,
)

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(CreditProperties::class)
class CreditConfig

enum class DeductionResult {
    /** 이번 호출로 차감했다 */
    DEDUCTED,

    /** 이 면접은 이미 차감되어 있다 (재요청). 다시 차감하지 않는다 */
    ALREADY_DEDUCTED,
}

enum class RefundResult {
    /** 이번 호출로 환불했다 */
    REFUNDED,

    /** 이 면접은 이미 환불되었다. 다시 환불하지 않는다 (면접당 최대 1회) */
    ALREADY_REFUNDED,

    /** 이 사용자가 이 면접으로 차감된 기록이 없어 환불할 것이 없다 */
    NOT_DEDUCTED,
}

/** 원장 항목 조회 결과 */
data class LedgerEntryView(
    val id: Long,
    val type: LedgerType,
    val amount: Int,
    val interviewId: Long?,
    val reason: RefundReason?,
    val createdAt: Instant,
    /** 운영자 부여, 회수의 사유 (개인정보를 가린 값) */
    val note: String? = null,
)

/** 운영자 부여, 회수 결과 */
data class AdminAdjustmentResult(
    val ledgerEntryId: Long,
    val userId: Long,
    val action: AdminCreditAction,
    val amount: Int,
    /** 처리 뒤 잔액 (같은 키 재전송이면 지금 잔액) */
    val balance: Int,
    /** 같은 Idempotency-Key로 다시 보낸 요청이라 다시 반영하지 않았으면 true */
    val replayed: Boolean,
)

/** 운영 대시보드의 최근 처리 내역. 이메일 같은 개인 식별 정보는 넣지 않는다 */
data class AdminAdjustmentView(
    val id: Long,
    /** 탈퇴한 사용자면 null (익명화) */
    val userId: Long?,
    val action: AdminCreditAction,
    val amount: Int,
    val reason: String,
    val adminId: Long,
    val createdAt: Instant,
)

/**
 * 이용권 원장, 차감, 환불 (REQ-CRD-01, 03, 04, 05 / ADR-006).
 *
 * 다른 모듈은 이 서비스로만 이용권을 다룬다.
 * - 면접 시작: [deductForInterview]. 잔액이 부족하면 `CREDIT_INSUFFICIENT`(402). 면접 생성과 같은 트랜잭션에서 부른다
 * - 면접 환불: [refundForInterview]. 환불할지는 면접 모듈이 판단한다(시스템 실패면 환불, 포기와 만료는 답변 0개일 때만).
 *   이 서비스는 "면접당 환불 최대 1회"와 "차감한 만큼만 환불"을 보장한다. 여러 번 불러도 안전하다(멱등)
 * - 충전: [purchase] (모의 결제, Idempotency-Key)
 * - 운영자 부여, 회수: [adjustByAdmin] (REQ-CRD-06, 07, Idempotency-Key)
 * - 조회: [balance], [ledger]
 */
@Service
class CreditService(
    private val wallets: CreditWalletRepository,
    private val ledgerEntries: CreditLedgerRepository,
    private val purchases: CreditPurchaseRepository,
    private val payments: PaymentGateway,
    private val props: CreditProperties,
    private val notices: ApplicationEventPublisher,
    private val clock: Clock,
) : CreditBalanceReader {

    /** 가입 지급 (REQ-AUTH-01). 사용자당 한 번만 기록된다. 가입 트랜잭션에 함께 묶인다. */
    @Transactional
    fun grantSignup(userId: Long) {
        if (props.signupGrant == 0) return
        val wallet = lockWallet(userId)
        if (record(userId, LedgerType.GRANT, props.signupGrant, null, null, LedgerKeys.signupGrant(userId))) {
            wallet.apply(props.signupGrant, clock.instant())
        }
    }

    /**
     * 면접 시작 차감 (REQ-CRD-03). 지갑 행을 잠근 뒤 잔액 확인과 원장 기록을 한 트랜잭션에서 한다.
     * 잔액이 부족하면 `CREDIT_INSUFFICIENT`(402). 같은 면접으로 다시 부르면 차감하지 않는다.
     */
    @Transactional
    fun deductForInterview(userId: Long, interviewId: Long): DeductionResult {
        val wallet = lockWallet(userId)
        val key = LedgerKeys.interviewUse(interviewId)
        ledgerEntries.findByIdempotencyKey(key)?.let { existing ->
            check(existing.userId == userId) { "다른 사용자의 면접으로 차감할 수 없습니다: interviewId=$interviewId" }
            return DeductionResult.ALREADY_DEDUCTED
        }
        val cost = props.interviewCost
        if (!wallet.canAfford(cost)) {
            throw BusinessException(ErrorCode.CREDIT_INSUFFICIENT, "잔여 이용권 ${wallet.balance}개")
        }
        if (!record(userId, LedgerType.USE, -cost, interviewId, null, key)) return DeductionResult.ALREADY_DEDUCTED
        wallet.apply(-cost, clock.instant())
        return DeductionResult.DEDUCTED
    }

    /**
     * 면접 환불 (REQ-CRD-04). 그 면접으로 차감한 만큼 돌려준다. 면접당 최대 1회이며 여러 번 불러도 안전하다.
     * 환불 여부의 판단(시스템 실패, 답변 0개인 포기나 만료)은 부르는 쪽(면접 모듈)이 한다.
     */
    @Transactional
    fun refundForInterview(userId: Long, interviewId: Long, reason: RefundReason): RefundResult {
        val wallet = lockWallet(userId)
        val use = ledgerEntries.findByIdempotencyKey(LedgerKeys.interviewUse(interviewId))
            ?.takeIf { it.userId == userId }
            ?: return RefundResult.NOT_DEDUCTED
        val amount = -use.amount
        if (!record(userId, LedgerType.REFUND, amount, interviewId, reason, LedgerKeys.interviewRefund(interviewId))) {
            return RefundResult.ALREADY_REFUNDED
        }
        wallet.apply(amount, clock.instant())
        return RefundResult.REFUNDED
    }

    /**
     * 모의 결제 충전 (REQ-CRD-02). 지갑 행을 잠가 같은 사용자의 요청을 줄 세운 뒤
     * 1. 같은 멱등 키의 결제가 있으면: 승인은 처음 결과를 그대로 돌려주고, 거절은 같은 거절을 다시 알린다(결제 요청 없음).
     *    시간 초과만 다시 결제한다. 같은 키를 다른 묶음에 쓰면 `DUPLICATE`(409)
     * 2. 결제 대행사에 승인을 요청한다. 승인되면 PURCHASE 원장 기록, 잔액 증가, 결제 상태를 같은 트랜잭션에서 남긴다
     * 3. 거절이면 `PAYMENT_DECLINED`(402), 시간 초과면 `PAYMENT_TIMEOUT`(504). 원장과 잔액은 바뀌지 않고 결제 기록만 남는다
     *
     * 실패 결과도 남겨야 같은 키 재전송에 같은 답을 주므로 BusinessException으로는 롤백하지 않는다.
     * 모의 결제는 바로 응답하므로 잠금을 쥔 채 부른다. 실제 결제 대행사를 붙이면 잠금 밖으로 옮겨야 한다.
     */
    @Transactional(noRollbackFor = [BusinessException::class])
    fun purchase(userId: Long, idempotencyKey: String?, bundle: Int?): PurchaseResult {
        val key = idempotencyKey?.trim().orEmpty()
        if (key.isEmpty() || key.length > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw BusinessException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key 헤더가 필요합니다 (1–${MAX_IDEMPOTENCY_KEY_LENGTH}자)")
        }
        PurchasePolicy.bundleViolation(bundle, props.purchaseBundles)?.let { throw BusinessException(ErrorCode.VALIDATION_FAILED, it) }
        val size = bundle!!

        val wallet = lockWallet(userId)
        val existing = purchases.findByUserIdAndIdempotencyKey(userId, key)
        if (existing != null) {
            if (existing.bundle != size) throw BusinessException(ErrorCode.DUPLICATE, "이 멱등 키는 다른 묶음의 결제에 이미 쓰였습니다")
            when (existing.status) {
                PurchaseStatus.APPROVED -> return PurchaseResult(existing.id, size, existing.balanceAfter!!, replayed = true)
                PurchaseStatus.DECLINED -> throw declined()
                PurchaseStatus.TIMED_OUT, PurchaseStatus.PENDING -> Unit // 다시 결제한다
            }
        }
        val purchase = existing ?: purchases.saveAndFlush(CreditPurchase(userId, key, size, clock.instant()))

        val outcome = try {
            payments.approve(PaymentRequest(userId, purchase.id, size, key))
        } catch (e: PaymentTimeoutException) {
            purchase.timeOut(clock.instant())
            throw BusinessException(ErrorCode.PAYMENT_TIMEOUT, "결제 응답이 늦어 충전하지 않았습니다. 같은 요청을 다시 보내면 안전하게 재시도합니다")
        }
        when (outcome) {
            is PaymentOutcome.Declined -> {
                purchase.decline(clock.instant())
                throw declined()
            }
            is PaymentOutcome.Approved -> {
                check(record(userId, LedgerType.PURCHASE, size, null, null, LedgerKeys.purchase(purchase.id))) {
                    "이미 충전된 결제입니다: purchaseId=${purchase.id}"
                }
                wallet.apply(size, clock.instant())
                purchase.approve(outcome.transactionId, wallet.balance, clock.instant())
                return PurchaseResult(purchase.id, size, wallet.balance, replayed = false)
            }
        }
    }

    private fun declined() = BusinessException(ErrorCode.PAYMENT_DECLINED, "결제가 거절되어 충전하지 않았습니다")

    /**
     * 운영자의 이용권 부여, 회수 (REQ-CRD-06, 07). 원장은 추가 전용이라 회수도 음수 기록(ADMIN_REVOKE)을 더한다.
     * 지갑 행을 잠근 뒤 1. 같은 멱등 키의 처리가 있으면 같은 내용일 때 다시 반영하지 않고 지금 잔액을 돌려주고,
     * 다른 내용이면 `DUPLICATE`(409) 2. 회수는 잠금 안에서 잔액을 확인해 모자라면 `INVALID_STATE`(409)
     * 3. 원장 기록과 잔액 반영을 같은 트랜잭션에서 한다. 면접 시작 차감과 같은 잠금으로 줄을 서므로 잔액은 음수가 되지 않는다.
     * [note]는 부르는 쪽(운영 모듈)이 개인정보를 가린 값이다.
     */
    @Transactional
    fun adjustByAdmin(
        userId: Long, adminId: Long, action: AdminCreditAction, amount: Int?, note: String?, idempotencyKey: String?,
    ): AdminAdjustmentResult {
        val key = idempotencyKey?.trim().orEmpty()
        if (key.isEmpty() || key.length > MAX_IDEMPOTENCY_KEY_LENGTH) {
            throw BusinessException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key 헤더가 필요합니다 (1–${MAX_IDEMPOTENCY_KEY_LENGTH}자)")
        }
        AdminCreditPolicy(props.adminAdjustMax, props.adminReasonMaxLength).violation(amount, note)
            ?.let { throw BusinessException(ErrorCode.VALIDATION_FAILED, it) }
        val size = amount!!
        val reason = note!!.trim()
        val ledgerKey = LedgerKeys.adminAdjustment(adminId, key)
        if (ledgerKey.length > MAX_LEDGER_KEY_LENGTH) {
            throw BusinessException(ErrorCode.VALIDATION_FAILED, "Idempotency-Key가 너무 깁니다")
        }

        val wallet = lockWallet(userId)
        ledgerEntries.findByIdempotencyKey(ledgerKey)?.let { existing ->
            val same = existing.userId == userId && existing.type == action.ledgerType &&
                existing.amount == action.delta(size) && existing.note == reason
            if (!same) throw BusinessException(ErrorCode.DUPLICATE, "이 멱등 키는 다른 처리에 이미 쓰였습니다")
            return AdminAdjustmentResult(existing.id, userId, action, size, wallet.balance, replayed = true)
        }
        if (!action.allows(wallet.balance, size)) {
            throw BusinessException(ErrorCode.INVALID_STATE, "잔액(${wallet.balance}개)보다 많이 회수할 수 없습니다")
        }
        check(record(userId, action.ledgerType, action.delta(size), null, null, ledgerKey, adminId, reason)) {
            "같은 키의 처리가 잠금 안에서 생겼습니다: $ledgerKey"
        }
        wallet.apply(action.delta(size), clock.instant())
        val entry = requireNotNull(ledgerEntries.findByIdempotencyKey(ledgerKey))
        return AdminAdjustmentResult(entry.id, userId, action, size, wallet.balance, replayed = false)
    }

    /** 운영자 부여, 회수 기록 최신순 [limit]건 */
    @Transactional(readOnly = true)
    fun recentAdminAdjustments(limit: Int): List<AdminAdjustmentView> =
        ledgerEntries.findRecentAdminAdjustments(limit).map {
            AdminAdjustmentView(
                id = it.id,
                userId = it.userId,
                action = if (it.type == LedgerType.ADMIN_GRANT) AdminCreditAction.GRANT else AdminCreditAction.REVOKE,
                amount = kotlin.math.abs(it.amount),
                reason = it.note.orEmpty(),
                adminId = requireNotNull(it.actorId),
                createdAt = it.createdAt,
            )
        }

    /** 잔액. 지갑이 없으면(아직 지급이나 차감이 없으면) 0 */
    @Transactional(readOnly = true)
    fun balance(userId: Long): Int = wallets.findById(userId).map { it.balance }.orElse(0)

    /** 내 원장 내역, 시간순 (REQ-CRD-05) */
    @Transactional(readOnly = true)
    fun ledger(userId: Long): List<LedgerEntryView> =
        ledgerEntries.findByUserIdOrderByCreatedAtAscIdAsc(userId).map {
            LedgerEntryView(it.id, it.type, it.amount, it.interviewId, it.reason, it.createdAt, it.note)
        }

    /** 지갑이 없으면 만들고 `SELECT … FOR UPDATE`로 잠근다. 같은 사용자의 잔액 변경은 여기서 차례를 기다린다. */
    private fun lockWallet(userId: Long): CreditWallet {
        wallets.insertIfAbsent(userId, clock.instant())
        return requireNotNull(wallets.findByUserIdForUpdate(userId))
    }

    /**
     * 원장에 추가한다. 같은 멱등 키가 이미 있으면 false.
     * 충전, 환불, 운영자 지급과 회수는 사용자에게 알린다(REQ-NTF-01). 가입 지급과 면접 사용은 사용자가 바로 보는 일이라 알리지 않는다
     */
    private fun record(
        userId: Long, type: LedgerType, amount: Int, interviewId: Long?, reason: RefundReason?, key: String,
        actorId: Long? = null, note: String? = null,
    ): Boolean {
        val inserted = ledgerEntries.insertIfAbsent(userId, type.name, amount, interviewId, reason?.name, key, clock.instant(), actorId, note) == 1
        val kind = when (type) {
            LedgerType.PURCHASE -> NoticeKind.CREDIT_PURCHASED
            LedgerType.REFUND -> NoticeKind.CREDIT_REFUNDED
            LedgerType.ADMIN_GRANT -> NoticeKind.CREDIT_GRANTED
            LedgerType.ADMIN_REVOKE -> NoticeKind.CREDIT_REVOKED
            else -> null
        }
        if (inserted && kind != null) notices.publishEvent(UserNotice(userId, kind, interviewId, kotlin.math.abs(amount)))
        return inserted
    }

    override fun balanceOf(userId: Long): Int = balance(userId)

    companion object {
        const val MAX_IDEMPOTENCY_KEY_LENGTH = 100

        /** 원장 idempotency_key 열 길이 */
        const val MAX_LEDGER_KEY_LENGTH = 100
    }
}

/** 가입(데모 계정 생성 포함)하면 같은 트랜잭션에서 무료 이용권을 지급한다. 지급이 실패하면 가입도 롤백된다. */
@Component
class SignupCreditGrantListener(private val credits: CreditService) {
    @EventListener
    fun on(event: UserRegistered) = credits.grantSignup(event.userId)
}
