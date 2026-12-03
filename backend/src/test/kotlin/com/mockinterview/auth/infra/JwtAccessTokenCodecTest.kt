package com.mockinterview.auth.infra

import com.mockinterview.auth.application.AuthProperties
import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.support.MutableClock
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.PlainHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.PlainJWT
import com.nimbusds.jwt.SignedJWT
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.util.Date

class JwtAccessTokenCodecTest {

    private val clock = MutableClock(Instant.parse("2026-12-05T00:00:00Z"))
    private val props = AuthProperties(jwtSecret = "unit-test-secret-unit-test-secret-0123456789")
    private val codec = JwtAccessTokenCodec(props, clock)
    private val user = CurrentUser(id = 42L, email = "user@example.com", isAdmin = true, isDemo = true)

    @Test
    fun `REQ-AUTH-02 발급한 액세스 토큰을 검증하면 같은 사용자 정보를 돌려준다`() {
        codec.verify(codec.issue(user)) shouldBe user
    }

    @Test
    fun `REQ-AUTH-02 액세스 토큰은 15분 직전까지 유효하고 15분이 되면 만료된다`() {
        val token = codec.issue(user)

        clock.advance(Duration.ofMinutes(15).minusSeconds(1))
        codec.verify(token) shouldBe user

        clock.advance(Duration.ofSeconds(1))
        codec.verify(token).shouldBeNull()
    }

    @Test
    fun `REQ-AUTH-02 서명이 다르거나 변조된 토큰은 거부한다`() {
        val token = codec.issue(user)
        val otherCodec = JwtAccessTokenCodec(AuthProperties(jwtSecret = "another-secret-another-secret-0123456789"), clock)

        otherCodec.verify(token).shouldBeNull()
        val (header, payload, signature) = token.split(".")
        codec.verify("$header.${payload.dropLast(2)}xx.$signature").shouldBeNull()
        codec.verify("not-a-jwt").shouldBeNull()
        codec.verify("").shouldBeNull()
    }

    @Test
    fun `REQ-AUTH-02 서명 없는 토큰(alg none)은 거부한다`() {
        val claims = JWTClaimsSet.Builder().subject("42").expirationTime(Date.from(clock.instant().plusSeconds(60)))
            .claim("email", "user@example.com").claim("admin", true).claim("demo", false).build()
        codec.verify(PlainJWT(PlainHeader(), claims).serialize()).shouldBeNull()
    }

    @Test
    fun `REQ-AUTH-02 필수 클레임이 빠진 토큰은 거부한다`() {
        val secret = java.security.MessageDigest.getInstance("SHA-256").digest(props.jwtSecret.toByteArray())
        val claims = JWTClaimsSet.Builder().subject("42").expirationTime(Date.from(clock.instant().plusSeconds(60))).build()
        val jwt = SignedJWT(JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims)
            .apply { sign(MACSigner(secret)) }
        codec.verify(jwt.serialize()).shouldBeNull()
    }
}
