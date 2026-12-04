package com.mockinterview.share.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.HexFormat

/** 공유 링크 상태. 취소가 만료보다 우선이다 */
enum class ShareLinkState { ACTIVE, EXPIRED, REVOKED }

/**
 * 공유 링크 규칙 (기획서 6.13절 REQ-SHR-01, 03, 7장 "공유 링크 만료 1 / 7 / 30일 (기본 7일)"). 순수 함수이고 변이 테스트 대상이다.
 * 만료는 "만료 시각 정각부터 만료"다(직전까지 열림).
 */
object ShareLinkPolicy {
    val ALLOWED_DAYS = listOf(1, 7, 30)
    const val DEFAULT_DAYS = 7

    const val PERIOD_MESSAGE = "공유 기간은 1일, 7일, 30일 중에서 고를 수 있습니다"

    fun periodViolation(days: Int): String? = if (days in ALLOWED_DAYS) null else PERIOD_MESSAGE

    fun expiresAt(createdAt: Instant, days: Int): Instant = createdAt.plus(Duration.ofDays(days.toLong()))

    fun state(expiresAt: Instant, revokedAt: Instant?, now: Instant): ShareLinkState = when {
        revokedAt != null -> ShareLinkState.REVOKED
        !now.isBefore(expiresAt) -> ShareLinkState.EXPIRED
        else -> ShareLinkState.ACTIVE
    }
}

/**
 * 공유 토큰 (REQ-SHR-01). 32바이트(256비트) 무작위 값을 패딩 없는 base64url로 쓴 43자다.
 * DB에는 SHA-256 해시(16진수 64자)만 저장한다. 원문은 만들 때 한 번만 작성자에게 돌려준다.
 */
object ShareTokens {
    private const val BYTES = 32
    const val LENGTH = 43
    private val FORMAT = Regex("^[A-Za-z0-9_-]{$LENGTH}$")

    fun generate(random: SecureRandom): String {
        val bytes = ByteArray(BYTES)
        random.nextBytes(bytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    fun hash(token: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.US_ASCII)))

    fun isWellFormed(token: String): Boolean = FORMAT.matches(token)
}

/** 리포트 공유 링크 (REQ-SHR-01~04). 면접 하나에 여러 개를 만들 수 있다 */
@Entity
@Table(name = "share_links")
class ShareLink(
    @Column(name = "interview_id", nullable = false)
    val interviewId: Long,

    /** 만든 사람 (면접 소유자) */
    @Column(name = "user_id", nullable = false)
    val userId: Long,

    @Column(name = "token_hash", nullable = false, length = 64, unique = true)
    val tokenHash: String,

    now: Instant,
    days: Int,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = now.truncatedTo(ChronoUnit.MICROS)

    @Column(name = "expires_at", nullable = false)
    val expiresAt: Instant = ShareLinkPolicy.expiresAt(createdAt, days)

    @Column(name = "revoked_at")
    var revokedAt: Instant? = null
        protected set

    /** 열람 횟수와 마지막 열람 시각 (REQ-SHR-04). 열람은 조건부 UPDATE로 올린다 */
    @Column(name = "view_count", nullable = false)
    var viewCount: Int = 0
        protected set

    @Column(name = "last_viewed_at")
    var lastViewedAt: Instant? = null
        protected set

    fun state(now: Instant): ShareLinkState = ShareLinkPolicy.state(expiresAt, revokedAt, now)

    /** 취소. 이미 취소했으면 그대로 둔다 */
    fun revoke(now: Instant) {
        if (revokedAt == null) revokedAt = now.truncatedTo(ChronoUnit.MICROS)
    }
}
