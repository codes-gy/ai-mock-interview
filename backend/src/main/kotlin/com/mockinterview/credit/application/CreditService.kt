package com.mockinterview.credit.application

import com.mockinterview.auth.application.CreditBalanceReader
import com.mockinterview.auth.application.UserRegistered
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.credit.domain.CreditWallet
import com.mockinterview.credit.domain.LedgerKeys
import com.mockinterview.credit.domain.LedgerType
import com.mockinterview.credit.domain.RefundReason
import com.mockinterview.credit.infra.CreditLedgerRepository
import com.mockinterview.credit.infra.CreditWalletRepository
import jakarta.validation.constraints.Min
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
)

/**
 * 이용권 원장, 차감, 환불 (REQ-CRD-01, 03, 04, 05 / ADR-006).
 *
 * 다른 모듈은 이 서비스로만 이용권을 다룬다.
 * - 면접 시작: [deductForInterview]. 잔액이 부족하면 `CREDIT_INSUFFICIENT`(402). 면접 생성과 같은 트랜잭션에서 부른다
 * - 면접 환불: [refundForInterview]. 환불할지는 면접 모듈이 판단한다(시스템 실패면 환불, 포기와 만료는 답변 0개일 때만).
 *   이 서비스는 "면접당 환불 최대 1회"와 "차감한 만큼만 환불"을 보장한다. 여러 번 불러도 안전하다(멱등)
 * - 조회: [balance], [ledger]
 */
@Service
class CreditService(
    private val wallets: CreditWalletRepository,
    private val ledgerEntries: CreditLedgerRepository,
    private val props: CreditProperties,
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

    /** 잔액. 지갑이 없으면(아직 지급이나 차감이 없으면) 0 */
    @Transactional(readOnly = true)
    fun balance(userId: Long): Int = wallets.findById(userId).map { it.balance }.orElse(0)

    /** 내 원장 내역, 시간순 (REQ-CRD-05) */
    @Transactional(readOnly = true)
    fun ledger(userId: Long): List<LedgerEntryView> =
        ledgerEntries.findByUserIdOrderByCreatedAtAscIdAsc(userId).map {
            LedgerEntryView(it.id, it.type, it.amount, it.interviewId, it.reason, it.createdAt)
        }

    /** 지갑이 없으면 만들고 `SELECT … FOR UPDATE`로 잠근다. 같은 사용자의 잔액 변경은 여기서 차례를 기다린다. */
    private fun lockWallet(userId: Long): CreditWallet {
        wallets.insertIfAbsent(userId, clock.instant())
        return requireNotNull(wallets.findByUserIdForUpdate(userId))
    }

    /** 원장에 추가한다. 같은 멱등 키가 이미 있으면 false. */
    private fun record(
        userId: Long, type: LedgerType, amount: Int, interviewId: Long?, reason: RefundReason?, key: String,
    ): Boolean = ledgerEntries.insertIfAbsent(userId, type.name, amount, interviewId, reason?.name, key, clock.instant()) == 1

    override fun balanceOf(userId: Long): Int = balance(userId)
}

/** 가입(데모 계정 생성 포함)하면 같은 트랜잭션에서 무료 이용권을 지급한다. 지급이 실패하면 가입도 롤백된다. */
@Component
class SignupCreditGrantListener(private val credits: CreditService) {
    @EventListener
    fun on(event: UserRegistered) = credits.grantSignup(event.userId)
}
