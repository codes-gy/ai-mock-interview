package com.mockinterview.support

import org.springframework.jdbc.core.JdbcTemplate
import java.time.Instant

/** 이용권 통합 테스트 도구. 사용자는 가입 흐름(BCrypt) 없이 바로 만든다. 이메일은 형식만 맞춘 가짜 값이다. */
object CreditSupport {
    /** 가입 이벤트 없이 사용자 행만 만든다. 지갑과 원장은 비어 있다. */
    fun JdbcTemplate.insertBareUser(email: String, now: Instant = IntegrationTest.DEFAULT_NOW): Long =
        requireNotNull(
            queryForObject(
                """
                INSERT INTO users (email, password_hash, role, is_demo, created_at)
                VALUES (?, 'not-a-real-hash', 'USER', FALSE, ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                email,
                java.sql.Timestamp.from(now),
            ),
        )

    fun JdbcTemplate.walletBalance(userId: Long): Int? =
        queryForList("SELECT balance FROM credit_wallets WHERE user_id = ?", Int::class.java, userId).singleOrNull()

    fun JdbcTemplate.ledgerSum(userId: Long): Int =
        requireNotNull(queryForObject("SELECT COALESCE(SUM(amount), 0) FROM credit_ledger WHERE user_id = ?", Int::class.java, userId))

    fun JdbcTemplate.ledgerTypes(userId: Long): List<String> =
        queryForList("SELECT type FROM credit_ledger WHERE user_id = ? ORDER BY id", String::class.java, userId).filterNotNull()

    fun JdbcTemplate.ledgerCount(): Int = requireNotNull(queryForObject("SELECT COUNT(*) FROM credit_ledger", Int::class.java))

    fun JdbcTemplate.refundCount(interviewId: Long): Int = requireNotNull(
        queryForObject("SELECT COUNT(*) FROM credit_ledger WHERE type = 'REFUND' AND interview_id = ?", Int::class.java, interviewId),
    )
}
