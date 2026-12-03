package com.mockinterview.llm.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Duration

class RetryPolicyTest {

    private val policy = RetryPolicy(maxRetries = 2, initialBackoff = Duration.ofMillis(500), multiplier = 2.0)

    @ParameterizedTest
    @EnumSource(value = LlmErrorType::class, names = ["TIMEOUT", "RATE_LIMITED", "SERVER_ERROR", "NETWORK_ERROR"])
    fun `REQ-LLM-02 일시적 오류는 2회까지만 재시도한다`(type: LlmErrorType) {
        policy.shouldRetry(type, retriesSoFar = 0) shouldBe true
        policy.shouldRetry(type, retriesSoFar = 1) shouldBe true
        policy.shouldRetry(type, retriesSoFar = 2) shouldBe false
    }

    @ParameterizedTest
    @EnumSource(value = LlmErrorType::class, names = ["CLIENT_ERROR", "REFUSAL", "TRUNCATED", "SCHEMA_INVALID", "OUTPUT_REJECTED", "UNKNOWN"])
    fun `REQ-LLM-02 일시적이지 않은 오류는 재시도하지 않는다`(type: LlmErrorType) {
        policy.shouldRetry(type, retriesSoFar = 0) shouldBe false
    }

    @Test
    fun `REQ-LLM-02 재시도 대기 시간은 지수적으로 늘어난다`() {
        policy.backoffBefore(1) shouldBe Duration.ofMillis(500)
        policy.backoffBefore(2) shouldBe Duration.ofMillis(1000)
        policy.backoffBefore(3) shouldBe Duration.ofMillis(2000)
    }
}
