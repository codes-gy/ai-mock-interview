package com.mockinterview.auth.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Duration
import java.time.Instant
import java.util.UUID

/**
 * 리프레시 토큰. 원문은 쿠키로만 전달하고 DB에는 SHA-256 해시만 저장한다.
 * 갱신할 때마다 같은 계열(familyId)의 새 토큰으로 교체하며(rotation),
 * 폐기된 토큰이나 교체된 뒤 유예 시간이 지난 토큰이 다시 쓰이면 탈취로 보고 계열 전체를 폐기한다(reuse detection). (ADR-003)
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

    enum class Status {
        ACTIVE,

        /** 교체된 지 유예 시간 이내. 여러 탭이 동시에 갱신한 것으로 보고 같은 계열에 새 토큰을 발급한다 (Issue #31) */
        GRACE,
        EXPIRED,

        /** 폐기되었거나, 교체된 뒤 유예 시간이 지나서 다시 쓰임. 탈취로 보고 계열 전체를 폐기한다 */
        REUSED,
    }

    /**
     * 판단 순서: 폐기됨(재사용) > 만료 > 교체 후 [reuseGrace] 이내(유예, 경계 포함) > 교체 후 유예 지남(재사용) > 사용 가능.
     * 만료된 토큰은 유예와 관계없이 만료다. 단, 교체된 지 오래된 토큰은 만료 여부보다 재사용 탐지를 먼저 한다.
     */
    fun status(now: Instant, reuseGrace: Duration): Status {
        val replaced = replacedAt
        return when {
            revokedAt != null -> Status.REUSED
            replaced != null && now.isAfter(replaced.plus(reuseGrace)) -> Status.REUSED
            !now.isBefore(expiresAt) -> Status.EXPIRED
            replaced != null -> Status.GRACE
            else -> Status.ACTIVE
        }
    }

    fun markReplaced(now: Instant) {
        replacedAt = replacedAt ?: now
    }

    fun revoke(now: Instant) {
        revokedAt = revokedAt ?: now
    }
}
