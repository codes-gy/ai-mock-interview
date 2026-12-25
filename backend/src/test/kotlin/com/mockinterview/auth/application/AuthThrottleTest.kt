package com.mockinterview.auth.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.support.MutableClock
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** REQ-AUTH-06 로그인과 가입 횟수 제한 */
class AuthThrottleTest {
    private val clock = MutableClock()
    private val throttle = AuthThrottle(AuthThrottle.Limits(), clock)

    private fun wrong(email: String = "a@example.com", ip: String = "203.0.113.1") = shouldThrow<BusinessException> {
        throttle.login(email, ip) { throw BusinessException(ErrorCode.UNAUTHENTICATED) }
    }.code

    private fun right(email: String = "a@example.com", ip: String = "203.0.113.1") = throttle.login(email, ip) { "ok" }

    private fun signup(ip: String = "203.0.113.1") = throttle.signup(ip) { "ok" }

    @Test
    fun `REQ-AUTH-06 경계 4번 틀려도 5번째에 맞으면 로그인된다`() {
        repeat(4) { wrong() shouldBe ErrorCode.UNAUTHENTICATED }
        right() shouldBe "ok"
    }

    @Test
    fun `REQ-AUTH-06 5번 틀리면 6번째부터 맞는 비밀번호도 429이고 비밀번호를 확인하지 않는다`() {
        repeat(5) { wrong() shouldBe ErrorCode.UNAUTHENTICATED }
        var checked = false

        val blocked = shouldThrow<BusinessException> { throttle.login("a@example.com", "203.0.113.1") { checked = true } }

        blocked.code shouldBe ErrorCode.RATE_LIMITED
        blocked.message shouldContain "15분"
        checked shouldBe false
    }

    @Test
    fun `REQ-AUTH-06 경계 막힌 뒤 15분이 되면 풀린다`() {
        repeat(5) { wrong() }
        clock.advance(Duration.ofMinutes(15).minusMillis(1))
        shouldThrow<BusinessException> { right() }.code shouldBe ErrorCode.RATE_LIMITED

        clock.advance(Duration.ofMillis(1))
        right() shouldBe "ok"
    }

    @Test
    fun `REQ-AUTH-06 막힌 동안의 요청은 막는 시간을 늘리지 않는다`() {
        repeat(5) { wrong() }
        clock.advance(Duration.ofMinutes(10))
        repeat(20) { wrong() shouldBe ErrorCode.RATE_LIMITED }
        clock.advance(Duration.ofMinutes(5))

        right() shouldBe "ok"
    }

    @Test
    fun `REQ-AUTH-06 경계 15분이 지난 실패는 세지 않는다`() {
        repeat(4) { wrong() }
        clock.advance(Duration.ofMinutes(15))
        repeat(4) { wrong() shouldBe ErrorCode.UNAUTHENTICATED }
        right() shouldBe "ok"
    }

    @Test
    fun `REQ-AUTH-06 성공하면 실패 횟수를 지운다`() {
        repeat(4) { wrong() }
        right()
        repeat(4) { wrong() shouldBe ErrorCode.UNAUTHENTICATED }
        right() shouldBe "ok"
    }

    @Test
    fun `REQ-AUTH-06 다른 IP와 다른 이메일은 막지 않는다`() {
        repeat(5) { wrong() }
        right(ip = "203.0.113.2") shouldBe "ok"
        right(email = "b@example.com") shouldBe "ok"
    }

    @Test
    fun `REQ-AUTH-06 이메일의 대소문자와 앞뒤 공백을 바꿔도 같은 이메일로 센다`() {
        listOf("a@example.com", "A@example.com", " a@example.com", "a@EXAMPLE.com ", "A@Example.Com").forEach { wrong(email = it) }
        shouldThrow<BusinessException> { right() }.code shouldBe ErrorCode.RATE_LIMITED
    }

    @Test
    fun `REQ-AUTH-06 동시에 보내도 비밀번호 확인은 5번까지만 한다`() {
        val pool = Executors.newFixedThreadPool(20)
        val gate = CountDownLatch(1)
        val codes = try {
            val futures = (1..20).map {
                pool.submit(Callable {
                    gate.await()
                    runCatching { throttle.login("a@example.com", "203.0.113.1") { Thread.sleep(50); throw BusinessException(ErrorCode.UNAUTHENTICATED) } }
                        .exceptionOrNull().let { (it as BusinessException).code }
                })
            }
            gate.countDown()
            futures.map { it.get() }
        } finally {
            pool.shutdown()
        }

        codes.count { it == ErrorCode.UNAUTHENTICATED } shouldBe 5
    }

    @Test
    fun `REQ-AUTH-06 경계 같은 IP에서 1시간에 5개까지 가입되고 6개째는 429, 1시간 뒤 다시 된다`() {
        repeat(5) { signup() shouldBe "ok" }
        shouldThrow<BusinessException> { signup() }.code shouldBe ErrorCode.RATE_LIMITED
        signup(ip = "203.0.113.2") shouldBe "ok"

        clock.advance(Duration.ofHours(1).minusMillis(1))
        shouldThrow<BusinessException> { signup() }.code shouldBe ErrorCode.RATE_LIMITED
        clock.advance(Duration.ofMillis(1))
        signup() shouldBe "ok"
    }

    @Test
    fun `REQ-AUTH-06 실패한 가입은 세지 않는다`() {
        repeat(10) {
            shouldThrow<BusinessException> { throttle.signup("203.0.113.1") { throw BusinessException(ErrorCode.DUPLICATE) } }.code shouldBe ErrorCode.DUPLICATE
        }
        repeat(5) { signup() shouldBe "ok" }
    }

    @Test
    fun `REQ-AUTH-06 확인하던 요청이 오류로 끝나도 그사이에 걸린 차단은 풀리지 않는다`() {
        shouldThrow<IllegalStateException> {
            throttle.login("a@example.com", "203.0.113.1") {
                right() // 다른 요청이 성공해 기록이 지워진다
                clock.advance(Duration.ofSeconds(1))
                repeat(5) { wrong() } // 새 기록으로 다시 막힌다
                error("DB 장애")
            }
        }

        shouldThrow<BusinessException> { right() }.code shouldBe ErrorCode.RATE_LIMITED
    }

    @Test
    fun `REQ-AUTH-06 다른 이메일로 많이 틀려서 기록이 가득 차도 막힌 계정은 계속 막는다`() {
        val small = AuthThrottle(AuthThrottle.Limits(maxKeys = 100), clock)
        fun wrong(email: String) = runCatching { small.login(email, "203.0.113.1") { throw BusinessException(ErrorCode.UNAUTHENTICATED) } }
        repeat(5) { wrong("target@example.com") }
        repeat(1_000) { i -> wrong("u$i@example.com") }

        shouldThrow<BusinessException> { small.login("target@example.com", "203.0.113.1") { "ok" } }.code shouldBe ErrorCode.RATE_LIMITED
        small.trackedKeys() shouldBe 100
    }

    @Test
    fun `REQ-AUTH-06 기록하는 키 개수에 상한이 있어 메모리가 계속 늘지 않는다`() {
        val small = AuthThrottle(AuthThrottle.Limits(maxKeys = 100), clock)
        repeat(1_000) { i -> runCatching { small.login("u$i@example.com", "203.0.113.1") { throw BusinessException(ErrorCode.UNAUTHENTICATED) } } }
        small.trackedKeys() shouldBe 100
    }
}
