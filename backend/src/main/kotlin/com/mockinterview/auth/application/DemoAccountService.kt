package com.mockinterview.auth.application

import com.mockinterview.auth.domain.EmailPolicy
import com.mockinterview.auth.domain.User
import com.mockinterview.auth.infra.UserRepository
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.slf4j.LoggerFactory
import org.springframework.boot.ApplicationArguments
import org.springframework.boot.ApplicationRunner
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Clock
import java.util.Base64

/** REQ-AUTH-05 공용 데모 계정. 심사자가 버튼 한 번으로 로그인한다. */
@Service
class DemoAccountService(
    private val props: DemoProperties,
    private val users: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val tokens: TokenService,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    private val email get() = EmailPolicy.normalize(props.email)

    @Transactional
    fun login(): AuthResult {
        if (!props.enabled) throw BusinessException(ErrorCode.NOT_FOUND)
        val user = ensureDemoUser()
        return AuthResult(user, tokens.issueFor(user))
    }

    /** 데모 계정이 없으면 만든다. 여러 인스턴스가 동시에 불러도 하나만 생긴다(멱등). */
    @Transactional
    fun ensureDemoUser(): User {
        users.findByEmail(email)?.let { return checkDemo(it) }
        // 비밀번호 로그인은 막혀 있으므로(AuthService.login) 아무도 모르는 무작위 값의 해시를 둔다
        val unusable = Base64.getEncoder().encodeToString(ByteArray(32).also(SecureRandom()::nextBytes))
        val created = users.insertDemoIfAbsent(email, requireNotNull(passwordEncoder.encode(unusable)), clock.instant()) == 1
        val user = checkDemo(requireNotNull(users.findByEmail(email)))
        // 이번 호출이 만든 경우에만 발행한다. 데모 계정도 일반 계정과 똑같이 가입 지급을 받는다
        if (created) events.publishEvent(UserRegistered(user.id))
        return user
    }

    private fun checkDemo(user: User): User {
        check(user.isDemo) { "데모 계정 이메일을 일반 사용자가 쓰고 있습니다: app.demo.email 설정을 확인하세요" }
        return user
    }
}

@Component
class DemoAccountInitializer(
    private val props: DemoProperties,
    private val demoAccounts: DemoAccountService,
) : ApplicationRunner {
    private val log = LoggerFactory.getLogger(javaClass)

    override fun run(args: ApplicationArguments) {
        if (!props.enabled) return
        demoAccounts.ensureDemoUser()
        log.info("데모 계정 준비됨")
    }
}
