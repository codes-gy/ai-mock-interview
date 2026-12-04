package com.mockinterview.share.domain

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldMatch
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.security.SecureRandom
import java.time.Duration
import java.time.Instant
import java.util.Base64

/** 공유 링크 규칙 (기획서 6.13절 REQ-SHR-01, 03) */
class ShareLinkPolicyTest {

    private val t0 = Instant.parse("2026-12-06T03:00:00Z")

    // ───────────── REQ-SHR-01 만료 기간 ─────────────

    @ParameterizedTest(name = "{0}일 허용")
    @ValueSource(ints = [1, 7, 30])
    fun `REQ-SHR-01 만료 기간은 1, 7, 30일 중에서 고른다`(days: Int) {
        ShareLinkPolicy.periodViolation(days).shouldBeNull()
        ShareLinkPolicy.expiresAt(t0, days) shouldBe t0.plus(Duration.ofDays(days.toLong()))
    }

    @ParameterizedTest(name = "{0}일 거부")
    @ValueSource(ints = [0, 2, 6, 8, 14, 31, -1])
    fun `REQ-SHR-01 그 외 기간은 거부한다`(days: Int) {
        ShareLinkPolicy.periodViolation(days).shouldNotBeNull()
    }

    @Test
    fun `REQ-SHR-01 기간을 고르지 않으면 7일`() {
        ShareLinkPolicy.DEFAULT_DAYS shouldBe 7
    }

    // ───────────── REQ-SHR-03 만료와 취소 ─────────────

    @Test
    fun `REQ-SHR-03 만료 시각 직전까지는 열리고 정각부터는 만료다`() {
        val expiresAt = ShareLinkPolicy.expiresAt(t0, 7)

        ShareLinkPolicy.state(expiresAt, revokedAt = null, now = expiresAt.minusMillis(1)) shouldBe ShareLinkState.ACTIVE
        ShareLinkPolicy.state(expiresAt, revokedAt = null, now = expiresAt) shouldBe ShareLinkState.EXPIRED
        ShareLinkPolicy.state(expiresAt, revokedAt = null, now = expiresAt.plusSeconds(1)) shouldBe ShareLinkState.EXPIRED
    }

    @Test
    fun `REQ-SHR-03 취소한 링크는 만료 전이라도 취소 상태다`() {
        val expiresAt = ShareLinkPolicy.expiresAt(t0, 7)

        ShareLinkPolicy.state(expiresAt, revokedAt = t0.plusSeconds(10), now = t0.plusSeconds(20)) shouldBe ShareLinkState.REVOKED
        // 취소가 만료보다 우선이다 (작성자에게 "취소함"으로 보인다)
        ShareLinkPolicy.state(expiresAt, revokedAt = t0, now = expiresAt.plusSeconds(1)) shouldBe ShareLinkState.REVOKED
    }

    // ───────────── REQ-SHR-01 토큰 ─────────────

    @Test
    fun `REQ-SHR-01 토큰은 256비트 무작위 값을 URL에 안전한 문자로 쓴 43자이고 매번 다르다`() {
        val random = SecureRandom()
        val tokens = (1..1_000).map { ShareTokens.generate(random) }

        tokens.toSet() shouldHaveSize 1_000
        tokens.forEach {
            it shouldMatch Regex("^[A-Za-z0-9_-]{43}$")
            Base64.getUrlDecoder().decode(it).size shouldBe 32 // 256비트 (요구 128비트 이상)
        }
    }

    @Test
    fun `REQ-SHR-01 저장하는 것은 토큰의 SHA-256 해시이고 원문과 다르며 같은 토큰은 같은 해시다`() {
        val token = ShareTokens.generate(SecureRandom())

        val hash = ShareTokens.hash(token)

        hash shouldMatch Regex("^[0-9a-f]{64}$")
        hash shouldNotBe token
        ShareTokens.hash(token) shouldBe hash
        ShareTokens.hash(token + "x") shouldNotBe hash
    }

    @Test
    fun `REQ-SHR-03 형식이 맞지 않는 토큰은 조회하지 않아도 없는 토큰이다`() {
        ShareTokens.isWellFormed("abc") shouldBe false
        ShareTokens.isWellFormed("a".repeat(43)) shouldBe true
        ShareTokens.isWellFormed("a".repeat(42) + "!") shouldBe false
        ShareTokens.isWellFormed("a".repeat(44)) shouldBe false
    }
}
