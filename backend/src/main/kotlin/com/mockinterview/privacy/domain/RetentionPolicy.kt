package com.mockinterview.privacy.domain

import java.time.Duration
import java.time.Instant

/**
 * 이력서 원본 보관 기한 (기획서 REQ-RET-01, 7장 "이력서 원본 보관 30일"). 순수 함수이고 변이 테스트 대상이다.
 *
 * 업로드 시각부터 지난 날수(24시간 단위, 버림)가 0일째부터 29일째까지는 보관하고, 30일째(정확히 30일 지난 시각)부터 파기 대상이다.
 * 예: 29일 23시 59분 59초가 지났으면 29일째라 보관, 30일 0분이 지났으면 30일째라 파기.
 */
object RetentionPolicy {
    const val RETENTION_DAYS = 30L

    /** 보관하는 마지막 날 (0일째부터 센다) */
    private const val LAST_RETAINED_DAY = RETENTION_DAYS - 1

    fun isOriginalExpired(uploadedAt: Instant, now: Instant): Boolean {
        if (now.isBefore(uploadedAt)) return false
        return Duration.between(uploadedAt, now).toDays() >= LAST_RETAINED_DAY
    }

    /**
     * 파기 후보를 DB에서 넓게 고르는 기준: 이 시각 이전에 올린 원본만 [isOriginalExpired]로 다시 판단한다.
     * 판단 자체는 이 함수가 아니라 [isOriginalExpired]가 한다(기준이 바뀌어도 한 곳만 고치도록).
     */
    fun candidateCutoff(now: Instant): Instant = now.minus(Duration.ofDays(LAST_RETAINED_DAY))
}
