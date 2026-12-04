package com.mockinterview.credit.infra

import com.mockinterview.credit.domain.CreditLedgerEntry
import com.mockinterview.credit.domain.CreditPurchase
import com.mockinterview.credit.domain.CreditWallet
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface CreditWalletRepository : JpaRepository<CreditWallet, Long> {
    /** 지갑 행을 `SELECT … FOR UPDATE`로 잠근다 (ADR-006). 같은 사용자의 차감, 환불, 지급은 여기서 줄을 선다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT w FROM CreditWallet w WHERE w.userId = :userId")
    fun findByUserIdForUpdate(@Param("userId") userId: Long): CreditWallet?

    /** 지갑이 없으면 잔액 0으로 만든다. 동시에 불러도 하나만 생긴다. */
    @Modifying
    @Query(
        value = """
            INSERT INTO credit_wallets (user_id, balance, updated_at)
            VALUES (:userId, 0, :now)
            ON CONFLICT (user_id) DO NOTHING
        """,
        nativeQuery = true,
    )
    fun insertIfAbsent(@Param("userId") userId: Long, @Param("now") now: Instant): Int
}

interface CreditLedgerRepository : JpaRepository<CreditLedgerEntry, Long> {
    fun findByIdempotencyKey(idempotencyKey: String): CreditLedgerEntry?

    /** 시간순 (같은 시각이면 기록 순) */
    fun findByUserIdOrderByCreatedAtAscIdAsc(userId: Long): List<CreditLedgerEntry>

    @Query("SELECT COALESCE(SUM(e.amount), 0) FROM CreditLedgerEntry e WHERE e.userId = :userId")
    fun sumByUserId(@Param("userId") userId: Long): Long

    /**
     * 원장에 추가한다. 같은 멱등 키가 이미 있으면 아무것도 하지 않고 0을 돌려준다.
     * 동시에 같은 키로 기록해도 유일 제약 때문에 한 건만 남는다.
     */
    @Modifying
    @Query(
        value = """
            INSERT INTO credit_ledger (user_id, type, amount, interview_id, reason, idempotency_key, created_at, actor_id, note)
            VALUES (:userId, :type, :amount, CAST(:interviewId AS BIGINT), CAST(:reason AS VARCHAR), :key, :now,
                    CAST(:actorId AS BIGINT), CAST(:note AS VARCHAR))
            ON CONFLICT (idempotency_key) DO NOTHING
        """,
        nativeQuery = true,
    )
    fun insertIfAbsent(
        @Param("userId") userId: Long,
        @Param("type") type: String,
        @Param("amount") amount: Int,
        @Param("interviewId") interviewId: Long?,
        @Param("reason") reason: String?,
        @Param("key") key: String,
        @Param("now") now: Instant,
        @Param("actorId") actorId: Long? = null,
        @Param("note") note: String? = null,
    ): Int

    /** 운영자 부여, 회수 기록 최신순 (운영 대시보드) */
    @Query(
        "SELECT e FROM CreditLedgerEntry e WHERE e.type IN (com.mockinterview.credit.domain.LedgerType.ADMIN_GRANT, " +
            "com.mockinterview.credit.domain.LedgerType.ADMIN_REVOKE) ORDER BY e.createdAt DESC, e.id DESC LIMIT :limit",
    )
    fun findRecentAdminAdjustments(@Param("limit") limit: Int): List<CreditLedgerEntry>
}

interface CreditPurchaseRepository : JpaRepository<CreditPurchase, Long> {
    fun findByUserIdAndIdempotencyKey(userId: Long, idempotencyKey: String): CreditPurchase?
}
