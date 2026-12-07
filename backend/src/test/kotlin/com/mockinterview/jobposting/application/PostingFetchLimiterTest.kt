package com.mockinterview.jobposting.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** REQ-JD-01 공고 페이지 읽기 요청 제한 (ADR-017): 사용자마다 1분에 5번, 한 번에 1건 */
class PostingFetchLimiterTest {

    private class TestClock(var now: Instant = Instant.parse("2026-12-07T00:00:00Z")) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
    }

    private val clock = TestClock()
    private val limiter = PostingFetchLimiter(PostingFetchLimiter.Limits(perMinute = 5, concurrent = 1), clock)

    @Test
    fun `REQ-JD-01 경계 1분에 5번까지 읽고 6번째는 429 RATE_LIMITED, 1분이 지나면 다시 읽는다`() {
        repeat(5) { limiter.acquire(1L).close() }

        shouldThrow<BusinessException> { limiter.acquire(1L) }.code shouldBe ErrorCode.RATE_LIMITED

        clock.now = clock.now.plus(Duration.ofSeconds(59))
        shouldThrow<BusinessException> { limiter.acquire(1L) }
        clock.now = clock.now.plus(Duration.ofSeconds(1))
        limiter.acquire(1L).close()
    }

    @Test
    fun `REQ-JD-01 한 사용자가 읽는 중이면 다음 읽기는 끝날 때까지 429다`() {
        val first = limiter.acquire(1L)

        shouldThrow<BusinessException> { limiter.acquire(1L) }.message shouldBe PostingFetchLimiter.BUSY_MESSAGE

        first.close()
        limiter.acquire(1L).close()
    }

    @Test
    fun `REQ-JD-01 제한은 사용자마다 따로 센다`() {
        repeat(5) { limiter.acquire(1L).close() }
        val other = limiter.acquire(2L)

        other.close()
    }

    @Test
    fun `REQ-JD-01 거절된 요청은 횟수에 세지 않는다`() {
        val busy = limiter.acquire(1L)
        repeat(3) { shouldThrow<BusinessException> { limiter.acquire(1L) } }
        busy.close()

        repeat(4) { limiter.acquire(1L).close() } // 처음 1번 + 4번 = 5번
        shouldThrow<BusinessException> { limiter.acquire(1L) }.message shouldBe PostingFetchLimiter.rateMessage(5)
    }
}
