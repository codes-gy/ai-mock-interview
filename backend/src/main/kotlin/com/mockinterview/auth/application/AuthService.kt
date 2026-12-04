package com.mockinterview.auth.application

import com.mockinterview.auth.domain.EmailPolicy
import com.mockinterview.auth.domain.PasswordPolicy
import com.mockinterview.auth.domain.Role
import com.mockinterview.auth.domain.User
import com.mockinterview.auth.infra.UserRepository
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.springframework.context.ApplicationEventPublisher
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class AuthService(
    private val users: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val tokens: TokenService,
    private val props: AuthProperties,
    private val demo: DemoProperties,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    /** 계정이 없을 때도 같은 시간이 걸리도록 비교에 쓰는 해시 (계정 존재 여부를 응답 시간으로 노출하지 않음) */
    private val dummyHash: String by lazy { requireNotNull(passwordEncoder.encode("timing-equalizer-password")) }

    /** REQ-AUTH-01 가입. 가입 즉시 로그인 상태가 된다. */
    @Transactional
    fun signup(email: String, password: String): AuthResult {
        val normalized = EmailPolicy.normalize(email)
        if (!EmailPolicy.isValid(normalized)) throw BusinessException(ErrorCode.VALIDATION_FAILED, EmailPolicy.MESSAGE)
        PasswordPolicy.violation(password)?.let { throw BusinessException(ErrorCode.VALIDATION_FAILED, it) }
        if (normalized == EmailPolicy.normalize(demo.email) || users.existsByEmail(normalized)) throw duplicate()

        val user = try {
            users.saveAndFlush(
                User(
                    email = normalized,
                    passwordHash = requireNotNull(passwordEncoder.encode(password)),
                    role = Role.forEmail(normalized, props.adminEmails),
                    isDemo = false,
                    createdAt = clock.instant(),
                ),
            )
        } catch (e: DataIntegrityViolationException) {
            throw duplicate() // 동시에 같은 이메일로 가입한 경우
        }
        events.publishEvent(UserRegistered(user.id)) // 같은 트랜잭션에서 이용권 지급 (REQ-AUTH-01)
        return AuthResult(user, tokens.issueFor(user))
    }

    /** REQ-AUTH-02 로그인. 계정이 없거나 비밀번호가 틀리면 같은 401을 돌려준다. */
    @Transactional
    fun login(email: String, password: String): AuthResult {
        val user = users.findByEmail(EmailPolicy.normalize(email))?.takeIf { it.isActive && !it.isDemo }
        val matches = !PasswordPolicy.exceedsBytes(password) &&
            passwordEncoder.matches(password, user?.passwordHash ?: dummyHash)
        if (user == null || !matches) {
            throw BusinessException(ErrorCode.UNAUTHENTICATED, "이메일 또는 비밀번호가 올바르지 않습니다")
        }
        user.role = Role.forEmail(user.email, props.adminEmails) // ADMIN_EMAILS 변경을 로그인 시 반영
        return AuthResult(user, tokens.issueFor(user))
    }

    @Transactional(readOnly = true)
    fun me(userId: Long): User =
        users.findById(userId).orElse(null)?.takeIf { it.isActive } ?: throw BusinessException(ErrorCode.UNAUTHENTICATED)

    private fun duplicate() = BusinessException(ErrorCode.DUPLICATE, "이미 가입된 이메일입니다")
}
