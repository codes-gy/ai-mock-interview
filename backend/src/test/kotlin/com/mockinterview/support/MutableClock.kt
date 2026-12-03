package com.mockinterview.support

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 테스트에서 시각을 고정하고 원하는 만큼 옮길 수 있는 Clock. (ADR-007)
 * 예: clock.advance(Duration.ofDays(30)) 로 "30일 뒤"를 기다리지 않고 검증한다.
 */
class MutableClock(
    @Volatile private var current: Instant = Instant.parse("2026-12-05T00:00:00Z"),
    private val zone: ZoneId = ZoneOffset.UTC,
) : Clock() {
    override fun instant(): Instant = current
    override fun getZone(): ZoneId = zone
    override fun withZone(zone: ZoneId): Clock = MutableClock(current, zone)

    fun setTo(instant: Instant) { current = instant }
    fun advance(duration: Duration) { current = current.plus(duration) }
}
