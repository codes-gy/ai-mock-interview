package com.mockinterview.auth.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.UUID

class RefreshTokenTest {

    private val now = Instant.parse("2026-12-05T00:00:00Z")
    private val ttl = Duration.ofDays(14)
    private val grace = Duration.ofSeconds(10)

    private fun token() = RefreshToken(
        userId = 1L, familyId = UUID.randomUUID(), tokenHash = "h".repeat(64), createdAt = now, expiresAt = now.plus(ttl),
    )

    @Test
    fun `REQ-AUTH-02 리프레시 토큰은 14일 직전까지 쓸 수 있고 14일이 되면 만료된다`() {
        val token = token()
        token.status(now.plus(ttl).minusSeconds(1), grace) shouldBe RefreshToken.Status.ACTIVE
        token.status(now.plus(ttl), grace) shouldBe RefreshToken.Status.EXPIRED
    }

    @Test
    fun `REQ-AUTH-02 유예 시간이 지난 뒤 교체된 토큰이 다시 오거나 폐기된 토큰이 오면 재사용으로 본다`() {
        token().apply { markReplaced(now) }.status(now.plus(grace).plusMillis(1), grace) shouldBe RefreshToken.Status.REUSED
        token().apply { revoke(now) }.status(now, grace) shouldBe RefreshToken.Status.REUSED
    }

    @Test
    fun `REQ-AUTH-02 교체 후 정확히 10초까지는 유예, 10초 1ms부터는 재사용이다`() {
        val token = token().apply { markReplaced(now) }

        token.status(now, grace) shouldBe RefreshToken.Status.GRACE
        token.status(now.plus(grace), grace) shouldBe RefreshToken.Status.GRACE
        token.status(now.plus(grace).plusMillis(1), grace) shouldBe RefreshToken.Status.REUSED
    }

    @Test
    fun `REQ-AUTH-02 교체 후 유예 시간 안이어도 폐기된 토큰은 재사용이다`() {
        val token = token().apply {
            markReplaced(now)
            revoke(now.plusSeconds(1))
        }

        token.status(now.plusSeconds(2), grace) shouldBe RefreshToken.Status.REUSED
    }

    @Test
    fun `REQ-AUTH-02 만료된 토큰은 유예 시간 안이어도 만료로 본다`() {
        val replacedAt = now.plus(ttl).minusSeconds(5)
        val token = token().apply { markReplaced(replacedAt) }

        token.status(replacedAt.plusSeconds(4), grace) shouldBe RefreshToken.Status.GRACE
        token.status(now.plus(ttl), grace) shouldBe RefreshToken.Status.EXPIRED
    }

    @Test
    fun `REQ-AUTH-02 유예 시간이 0이면 교체와 같은 시각까지만 유예이고 그 뒤는 재사용이다`() {
        token().apply { markReplaced(now) }.status(now, Duration.ZERO) shouldBe RefreshToken.Status.GRACE
        token().apply { markReplaced(now) }.status(now.plusMillis(1), Duration.ZERO) shouldBe RefreshToken.Status.REUSED
    }

    @Test
    fun `REQ-AUTH-02 이미 폐기된 토큰을 다시 폐기해도 처음 폐기 시각을 유지한다`() {
        val token = token().apply { revoke(now) }
        token.revoke(now.plusSeconds(60))
        token.revokedAt shouldBe now
    }
}
