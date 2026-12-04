package com.mockinterview.credit.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** 원장 항목 유형 (기획서 9장 CreditLedger) */
enum class LedgerType {
    /** 가입 지급 */
    GRANT,

    /** 모의 결제 충전 (REQ-CRD-02, Issue #13) */
    PURCHASE,

    /** 면접 시작 차감 */
    USE,

    /** 면접 환불 */
    REFUND,
}

/**
 * 환불 사유. 환불할지 말지는 면접 모듈이 판단하고(기획서 8장 상태 머신), 이용권 모듈은 사유를 기록만 한다.
 */
enum class RefundReason {
    /** 질문 생성, 채점 등 시스템 원인으로 면접 `FAILED` */
    SYSTEM_FAILURE,

    /** 답변 0개인 상태에서 사용자 포기(`ABANDONED`) */
    ABANDONED_WITHOUT_ANSWER,

    /** 답변 0개인 상태에서 만료(`EXPIRED`) */
    EXPIRED_WITHOUT_ANSWER,
}

/** 원장의 멱등 키. 같은 키는 원장에 한 번만 기록된다(유일 제약). */
object LedgerKeys {
    fun signupGrant(userId: Long) = "signup-grant:$userId"

    fun interviewUse(interviewId: Long) = "interview-use:$interviewId"

    fun interviewRefund(interviewId: Long) = "interview-refund:$interviewId"

    /** 승인된 결제 한 건의 충전 (REQ-CRD-02). 결제 건마다 하나라서 같은 결제가 두 번 충전되지 않는다 */
    fun purchase(purchaseId: Long) = "purchase:$purchaseId"
}

/**
 * 사용자당 하나인 이용권 지갑. 잔액은 원장 합계와 항상 같다 (ADR-006).
 * 잔액을 바꾸는 쪽은 이 행을 `SELECT … FOR UPDATE`로 잠근 뒤 원장 기록과 함께 [apply]를 부른다.
 */
@Entity
@Table(name = "credit_wallets")
class CreditWallet(
    @Id
    @Column(name = "user_id")
    val userId: Long,

    balance: Int,

    updatedAt: Instant,
) {
    @Column(nullable = false)
    var balance: Int = balance
        protected set

    @Column(name = "updated_at", nullable = false)
    var updatedAt: Instant = updatedAt
        protected set

    fun canAfford(amount: Int): Boolean = balance >= amount

    /** 원장에 기록한 증감을 잔액에 반영한다. 잔액은 음수가 될 수 없다. */
    fun apply(delta: Int, at: Instant) {
        val next = balance + delta
        require(next >= 0) { "이용권 잔액은 음수가 될 수 없습니다 (현재 $balance, 증감 $delta)" }
        balance = next
        updatedAt = at
    }
}

/** 원장 항목. 추가만 하고 수정하거나 삭제하지 않는다. 기록은 리포지토리의 `insertIfAbsent`로만 한다. */
@Entity
@Table(name = "credit_ledger")
class CreditLedgerEntry(
    @Id
    val id: Long,

    @Column(name = "user_id")
    val userId: Long?,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    val type: LedgerType,

    @Column(nullable = false)
    val amount: Int,

    @Column(name = "interview_id")
    val interviewId: Long?,

    @Enumerated(EnumType.STRING)
    @Column(length = 40)
    val reason: RefundReason?,

    @Column(name = "idempotency_key", nullable = false, length = 100)
    val idempotencyKey: String,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
)
