package com.mockinterview.privacy.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant

class RetentionPolicyTest {

    private val uploaded = Instant.parse("2026-12-05T09:30:00Z")

    @Test
    fun `REQ-RET-01 경계 업로드 후 29일 23시 59분 59초까지는 원본을 보관한다`() {
        RetentionPolicy.isOriginalExpired(uploaded, uploaded.plus(Duration.ofDays(30)).minusSeconds(1)) shouldBe false
        RetentionPolicy.isOriginalExpired(uploaded, uploaded.plus(Duration.ofDays(29)).plus(Duration.ofHours(23)).plus(Duration.ofMinutes(59))) shouldBe false
    }

    @Test
    fun `REQ-RET-01 경계 업로드 후 정확히 30일부터 파기 대상이다`() {
        RetentionPolicy.isOriginalExpired(uploaded, uploaded.plus(Duration.ofDays(30))) shouldBe true
        RetentionPolicy.isOriginalExpired(uploaded, uploaded.plus(Duration.ofDays(45))) shouldBe true
    }

    @Test
    fun `REQ-RET-01 경계 29일 정각은 아직 보관한다 (하루 일찍 지우지 않는다)`() {
        RetentionPolicy.isOriginalExpired(uploaded, uploaded.plus(Duration.ofDays(29))) shouldBe false
    }

    @Test
    fun `REQ-RET-01 업로드 직후와 시계가 뒤로 간 경우는 보관한다`() {
        RetentionPolicy.isOriginalExpired(uploaded, uploaded) shouldBe false
        RetentionPolicy.isOriginalExpired(uploaded, uploaded.minusSeconds(60)) shouldBe false
    }

    @Test
    fun `REQ-RET-01 파기 후보를 넓게 고르는 기준 시각은 보관 마지막 날의 시작이다`() {
        val now = Instant.parse("2027-01-10T00:00:00Z")
        RetentionPolicy.candidateCutoff(now) shouldBe now.minus(Duration.ofDays(29))
        RetentionPolicy.RETENTION_DAYS shouldBe 30
    }
}
