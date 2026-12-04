package com.mockinterview.auth.application

import com.mockinterview.auth.domain.RefreshToken
import com.mockinterview.auth.domain.Role
import com.mockinterview.auth.domain.User
import com.mockinterview.auth.infra.JwtAccessTokenCodec
import com.mockinterview.auth.infra.RefreshTokenRepository
import com.mockinterview.auth.infra.UserRepository
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.util.Base64
import java.util.HexFormat
import java.util.UUID

/** 쿠키로 내려보낼 토큰 원문 */
data class IssuedTokens(val accessToken: String, val refreshToken: String)

/** 로그인 성공 결과 */
data class AuthResult(val user: User, val tokens: IssuedTokens)

/**
 * 액세스 토큰(JWT, 15분)과 리프레시 토큰(불투명 값, 14일) 발급, 교체, 폐기. (ADR-003)
 */
@Service
class TokenService(
    private val props: AuthProperties,
    private val clock: Clock,
    private val accessTokens: JwtAccessTokenCodec,
    private val refreshTokens: RefreshTokenRepository,
    private val users: UserRepository,
) {
    private val random = SecureRandom()

    /** 새 로그인: 새 계열의 리프레시 토큰을 만든다. */
    @Transactional
    fun issueFor(user: User): IssuedTokens = issue(user, UUID.randomUUID())

    /**
     * 리프레시 토큰을 새 토큰으로 교체한다.
     * 교체된 지 [AuthProperties.refreshReuseGrace] 이내의 토큰이면 여러 탭의 동시 갱신으로 보고 같은 계열에 새 토큰을 발급한다.
     * 폐기된 토큰이나 유예 시간이 지난 교체 토큰이면 탈취로 보고 같은 계열을 모두 폐기한 뒤 401을 던진다.
     * 폐기는 예외와 함께 커밋되어야 하므로 BusinessException으로는 롤백하지 않는다.
     */
    @Transactional(noRollbackFor = [BusinessException::class])
    fun refresh(rawToken: String?): IssuedTokens {
        val now = clock.instant()
        val token = rawToken?.takeIf { it.isNotBlank() }?.let { refreshTokens.findByHashForUpdate(hash(it)) }
            ?: throw unauthenticated()
        when (token.status(now, props.refreshReuseGrace)) {
            RefreshToken.Status.REUSED -> {
                refreshTokens.revokeFamily(token.familyId, now)
                throw unauthenticated()
            }
            RefreshToken.Status.EXPIRED -> throw unauthenticated()
            RefreshToken.Status.ACTIVE, RefreshToken.Status.GRACE -> Unit
        }
        val user = users.findById(token.userId).orElse(null)?.takeIf { it.isActive } ?: throw unauthenticated()
        token.markReplaced(now) // 유예 상태면 처음 교체 시각을 유지한다(유예 시간이 늘어나지 않음)
        return issue(user, token.familyId)
    }

    /** 로그아웃: 토큰이 속한 계열을 폐기한다. 모르는 토큰이면 아무것도 하지 않는다. */
    @Transactional
    fun revoke(rawToken: String?) {
        val token = rawToken?.takeIf { it.isNotBlank() }?.let { refreshTokens.findByHashForUpdate(hash(it)) } ?: return
        refreshTokens.revokeFamily(token.familyId, clock.instant())
    }

    private fun issue(user: User, familyId: UUID): IssuedTokens {
        val now = clock.instant()
        val raw = newRawToken()
        refreshTokens.save(
            RefreshToken(
                userId = user.id, familyId = familyId, tokenHash = hash(raw),
                createdAt = now, expiresAt = now.plus(props.refreshTokenTtl),
            ),
        )
        return IssuedTokens(accessToken = accessTokens.issue(user.toCurrentUser()), refreshToken = raw)
    }

    /** 256비트 무작위 값 (base64url, 43자) */
    private fun newRawToken(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
    }

    private fun unauthenticated() = BusinessException(ErrorCode.UNAUTHENTICATED)

    companion object {
        fun hash(raw: String): String =
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.toByteArray(Charsets.UTF_8)))
    }
}

fun User.toCurrentUser() = CurrentUser(id = id, email = email, isAdmin = role == Role.ADMIN, isDemo = isDemo)
