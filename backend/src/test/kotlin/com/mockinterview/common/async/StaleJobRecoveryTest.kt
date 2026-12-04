package com.mockinterview.common.async

import com.mockinterview.support.MutableClock
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class StaleJobRecoveryTest {

    private val now = Instant.parse("2026-12-05T00:10:00Z")
    private val clock = MutableClock(now)

    private class RecordingHandler(override val name: String, private val result: Int = 0, private val fail: Boolean = false) : StaleJobHandler {
        val cutoffs = mutableListOf<Instant>()
        override fun failStaleJobs(staleBefore: Instant): Int {
            cutoffs += staleBefore
            if (fail) error("$name 실패")
            return result
        }
    }

    @Test
    fun `TECH 등록된 모든 모듈에 현재 시각에서 기준 시간을 뺀 시각을 넘긴다`() {
        val a = RecordingHandler("a", result = 2)
        val b = RecordingHandler("b", result = 0)
        val recovery = StaleJobRecovery(listOf(a, b), AsyncProperties(staleAfter = Duration.ofMinutes(5)), clock)

        recovery.recoverStaleJobs() shouldBe mapOf("a" to 2, "b" to 0)

        a.cutoffs shouldBe listOf(Instant.parse("2026-12-05T00:05:00Z"))
        b.cutoffs shouldBe listOf(Instant.parse("2026-12-05T00:05:00Z"))
    }

    @Test
    fun `TECH 한 모듈이 실패해도 나머지 모듈의 복구는 진행된다`() {
        val broken = RecordingHandler("broken", fail = true)
        val ok = RecordingHandler("ok", result = 1)
        val recovery = StaleJobRecovery(listOf(broken, ok), AsyncProperties(), clock)

        recovery.recoverStaleJobs() shouldBe mapOf("ok" to 1)
        ok.cutoffs.size shouldBe 1
    }
}
