package com.mockinterview.auth.application

import com.mockinterview.auth.domain.EmailPolicy
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * 로그인과 가입 횟수 제한 (REQ-AUTH-06). 넘으면 429 `RATE_LIMITED`.
 *
 * - 로그인: 같은 이메일과 IP로 [Limits.loginWindow] 안에 [Limits.loginFailures]번 실패하면 [Limits.loginBlock] 동안 막는다.
 *   이메일만으로 막으면 남이 일부러 틀려서 계정 주인을 막을 수 있어 IP와 함께 센다. 없는 이메일도 똑같이 세어 계정이 있는지 드러내지 않는다.
 * - 가입: 같은 IP에서 [Limits.signupWindow] 안에 만든 계정이 [Limits.signupsPerIp]개면 막는다. 실패한 가입은 세지 않는다.
 * - 비밀번호 확인이 끝나기 전에 먼저 한 번으로 세어, 동시에 보내도 한도를 넘지 않는다.
 *
 * 기록은 서버 메모리에 둔다(웹 서버 한 대 기준, 공고 읽기 제한과 같음). 재시작하면 비워지고, [Limits.maxKeys]개를 넘으면 막고 있지 않은 것 중 오래된 것부터 버린다.
 */
@Component
class AuthThrottle(private val limits: Limits, private val clock: Clock) {

    @ConfigurationProperties("app.auth-throttle")
    data class Limits(
        val loginFailures: Int = 5,
        val loginWindow: Duration = Duration.ofMinutes(15),
        val loginBlock: Duration = Duration.ofMinutes(15),
        val signupsPerIp: Int = 5,
        val signupWindow: Duration = Duration.ofHours(1),
        val maxKeys: Int = 10_000,
    )

    private class Attempts {
        val at = ArrayDeque<Instant>()
        var blockedUntil: Instant? = null
    }

    /**
     * 키마다 기록을 돌려준다. 가득 찼으면 가장 오래된 것부터 버리되, 막고 있는 기록은 남긴다.
     * 그러지 않으면 다른 이메일로 많이 틀려서 차단을 밀어낼 수 있다. 모두 막힌 기록이면 가장 오래된 것을 버린다.
     */
    private fun <K> LinkedHashMap<K, Attempts>.recordOf(key: K, now: Instant): Attempts {
        this[key]?.let { return it }
        if (size >= limits.maxKeys) {
            remove(entries.firstOrNull { (_, record) -> record.blockedUntil?.isAfter(now) != true }?.key ?: keys.first())
        }
        return Attempts().also { this[key] = it }
    }

    private val lock = Any()
    private val logins = LinkedHashMap<Pair<String, String>, Attempts>()
    private val signups = LinkedHashMap<String, Attempts>()

    /** [attempt]가 `UNAUTHENTICATED`로 끝나면 실패로 센다. 성공하면 그동안의 실패를 지운다 */
    fun <T> login(email: String, ip: String, attempt: () -> T): T {
        val key = EmailPolicy.normalize(email).take(EmailPolicy.MAX_LENGTH) to ip
        val now = clock.instant()
        synchronized(lock) {
            logins[key]?.blockedUntil?.let { until ->
                if (now.isBefore(until)) throw blocked("로그인 시도가 너무 많습니다. ${minutesLeft(now, until)}분 뒤에 다시 시도해 주세요")
                logins.remove(key)
            }
            val record = logins.recordOf(key, now)
            record.dropBefore(now.minus(limits.loginWindow))
            record.at.addLast(now)
            if (record.at.size >= limits.loginFailures) record.blockedUntil = now.plus(limits.loginBlock)
        }
        return try {
            attempt().also { synchronized(lock) { logins.remove(key) } }
        } catch (e: Throwable) {
            // 비밀번호가 틀린 것이 아닌 오류(DB 장애 등)는 세지 않는다
            if ((e as? BusinessException)?.code != ErrorCode.UNAUTHENTICATED) synchronized(lock) { logins[key]?.undo(now) }
            throw e
        }
    }

    /** [create]가 끝까지 성공한 가입만 센다 */
    fun <T> signup(ip: String, create: () -> T): T {
        val now = clock.instant()
        synchronized(lock) {
            val record = signups.recordOf(ip, now)
            record.dropBefore(now.minus(limits.signupWindow))
            if (record.at.size >= limits.signupsPerIp) {
                val left = minutesLeft(now, record.at.first().plus(limits.signupWindow))
                throw blocked("이 네트워크에서 만든 계정이 너무 많습니다. ${left}분 뒤에 다시 시도해 주세요")
            }
            record.at.addLast(now)
        }
        return try {
            create()
        } catch (e: Throwable) {
            synchronized(lock) { signups[ip]?.undo(now) }
            throw e
        }
    }

    /** 기록하고 있는 키 개수 (메모리 상한 확인용) */
    fun trackedKeys(): Int = synchronized(lock) { logins.size + signups.size }

    /** 테스트가 기록을 비운다 */
    fun clear() = synchronized(lock) {
        logins.clear()
        signups.clear()
    }

    private fun Attempts.dropBefore(from: Instant) {
        while (at.isNotEmpty() && !at.first().isAfter(from)) at.removeFirst()
    }

    private fun Attempts.undo(time: Instant) {
        at.remove(time)
        // 그사이 다른 요청들이 한도를 채웠으면 그 차단은 남긴다
        if (at.size < limits.loginFailures) blockedUntil = null
    }

    private fun minutesLeft(now: Instant, until: Instant): Long = Duration.between(now, until).plusSeconds(59).toMinutes().coerceAtLeast(1)

    private fun blocked(message: String) = BusinessException(ErrorCode.RATE_LIMITED, message)
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthThrottle.Limits::class)
class AuthThrottleConfig
