package com.mockinterview.credit.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 모의 결제 한 건의 상태 (REQ-CRD-02) */
enum class PurchaseStatus {
    /** 결제 대행사에 요청하는 중. 같은 트랜잭션 안에서만 보이고 이 상태로 저장되지 않는다 */
    PENDING,

    /** 승인되어 충전함. 최종 결과 */
    APPROVED,

    /** 거절됨. 최종 결과, 충전 없음 */
    DECLINED,

    /** 응답 시간 초과. 충전 없음. 같은 멱등 키로 다시 결제할 수 있다 */
    TIMED_OUT,
}

/** 충전 묶음 정책 (기획서 7장: 5, 10, 30개). 허용 묶음은 설정(app.credit.purchase-bundles)에서 받는다. */
object PurchasePolicy {
    /** 허용하지 않는 묶음이면 사용자에게 보여 줄 사유, 허용하면 null */
    fun bundleViolation(bundle: Int?, allowed: List<Int>): String? =
        if (bundle != null && bundle in allowed) null else "충전 묶음은 ${allowed.joinToString(", ")}개 중 하나여야 합니다"
}

/**
 * 모의 결제 요청 한 건. 사용자와 멱등 키(Idempotency-Key)마다 하나다 (유일 제약).
 * 같은 키로 다시 오면 승인과 거절은 저장된 결과를 그대로 돌려주고, 시간 초과만 다시 결제한다.
 */
@Entity
@Table(name = "credit_purchases")
class CreditPurchase(
    @Column(name = "user_id")
    val userId: Long?,

    @Column(name = "idempotency_key", nullable = false, length = 100)
    val idempotencyKey: String,

    @Column(nullable = false)
    val bundle: Int,

    now: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var status: PurchaseStatus = PurchaseStatus.PENDING
        protected set

    /** 결제 대행사의 거래 번호 (승인만) */
    @Column(name = "pg_transaction_id", length = 100)
    var pgTransactionId: String? = null
        protected set

    /** 승인 직후 잔액. 같은 키 재전송에 같은 결과를 돌려주려고 남긴다 */
    @Column(name = "balance_after")
    var balanceAfter: Int? = null
        protected set

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = now

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = now
        protected set

    /** 같은 키로 다시 결제할 수 있는가 (시간 초과만) */
    val canRetry: Boolean get() = status == PurchaseStatus.TIMED_OUT

    fun approve(transactionId: String, balance: Int, at: Instant) = finish(PurchaseStatus.APPROVED, at) {
        pgTransactionId = transactionId
        balanceAfter = balance
    }

    fun decline(at: Instant) = finish(PurchaseStatus.DECLINED, at) {}

    fun timeOut(at: Instant) = finish(PurchaseStatus.TIMED_OUT, at) {}

    private inline fun finish(next: PurchaseStatus, at: Instant, update: () -> Unit) {
        check(status == PurchaseStatus.PENDING || status == PurchaseStatus.TIMED_OUT) { "이미 끝난 결제입니다: $status" }
        update()
        status = next
        updatedAt = at
    }
}
