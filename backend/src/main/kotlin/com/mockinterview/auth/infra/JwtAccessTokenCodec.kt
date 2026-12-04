package com.mockinterview.auth.infra

import com.mockinterview.auth.application.AuthProperties
import com.mockinterview.auth.application.CurrentUser
import com.nimbusds.jose.JOSEObjectType
import com.nimbusds.jose.JWSAlgorithm
import com.nimbusds.jose.JWSHeader
import com.nimbusds.jose.crypto.MACSigner
import com.nimbusds.jose.crypto.MACVerifier
import com.nimbusds.jwt.JWTClaimsSet
import com.nimbusds.jwt.SignedJWT
import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.time.Clock
import java.util.Date

/**
 * 액세스 토큰(JWT, HS256) 발급, 검증. 만료는 주입된 Clock 기준으로 판단한다. (ADR-003, ADR-007)
 * 서명 키는 JWT_SECRET의 SHA-256(256비트)이다.
 */
@Component
class JwtAccessTokenCodec(
    private val props: AuthProperties,
    private val clock: Clock,
) {
    private val key = MessageDigest.getInstance("SHA-256").digest(props.jwtSecret.toByteArray(Charsets.UTF_8))
    private val signer = MACSigner(key)
    private val verifier = MACVerifier(key)

    fun issue(user: CurrentUser): String {
        val now = clock.instant()
        val claims = JWTClaimsSet.Builder()
            .subject(user.id.toString())
            .issueTime(Date.from(now))
            .expirationTime(Date.from(now.plus(props.accessTokenTtl)))
            .claim(EMAIL, user.email)
            .claim(ADMIN, user.isAdmin)
            .claim(DEMO, user.isDemo)
            .build()
        val header = JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build()
        return SignedJWT(header, claims).apply { sign(signer) }.serialize()
    }

    /** 서명, 만료, 필수 클레임을 모두 통과하면 사용자, 아니면 null */
    fun verify(token: String): CurrentUser? = try {
        val jwt = SignedJWT.parse(token)
        if (jwt.header.algorithm != JWSAlgorithm.HS256 || !jwt.verify(verifier)) {
            null
        } else {
            val claims = jwt.jwtClaimsSet
            val expiresAt = claims.expirationTime?.toInstant()
            if (expiresAt == null || !clock.instant().isBefore(expiresAt)) {
                null
            } else {
                CurrentUser(
                    id = claims.subject.toLong(),
                    email = claims.getStringClaim(EMAIL) ?: return null,
                    isAdmin = claims.getBooleanClaim(ADMIN) ?: return null,
                    isDemo = claims.getBooleanClaim(DEMO) ?: return null,
                )
            }
        }
    } catch (e: Exception) {
        null // 형식 오류, 서명 없음(alg none) 등
    }

    private companion object {
        const val EMAIL = "email"
        const val ADMIN = "admin"
        const val DEMO = "demo"
    }
}
