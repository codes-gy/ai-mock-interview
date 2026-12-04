package com.mockinterview.auth.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.util.UUID

/**
 * 리프레시 토큰. 원문은 쿠키로만 전달하고 DB에는 SHA-256 해시만 저장한다.
 * 갱신할 때마다 같은 계열(familyId)의 새 토큰으로 교체하며(rotation),
 * 교체, 폐기된 토큰이 다시 쓰이면 탈취로 보고 계열 전체를 폐기한다(reuse detection). (ADR-003)
 */
@Entity
@Table(name = "refresh_tokens")
class RefreshToken(
    @Column(name = "user_id", nullable = false)
    val userId: Long,

    /** 한 번의 로그인에서 이어지는 토큰들의 계열 */
    @Column(name = "family_id", nullable = false)
    val familyId: UUID,

    @Column(name = "token_hash", nullable = false, unique = true, length = 64)
    val tokenHash: String,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,

    @Column(name = "expires_at", nullable = false)
    val expiresAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Column(name = "replaced_at")
    var replacedAt: Instant? = null
        protected set

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null
        protected set

    enum class Status { ACTIVE, EXPIRED, REUSED }

    fun status(now: Instant): Status = when {
        replacedAt != null || revokedAt != null -> Status.REUSED
        !now.isBefore(expiresAt) -> Status.EXPIRED
        else -> Status.ACTIVE
    }

    fun markReplaced(now: Instant) {
        replacedAt = replacedAt ?: now
    }

    fun revoke(now: Instant) {
        revokedAt = revokedAt ?: now
    }
}
