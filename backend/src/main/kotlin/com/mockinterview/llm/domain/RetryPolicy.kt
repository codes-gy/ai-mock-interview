package com.mockinterview.llm.domain

import java.time.Duration

/**
 * 일시적 오류 재시도 정책 (REQ-LLM-02). 값은 설정(`app.llm.*`)에서 받는다.
 *
 * @param maxRetries 첫 호출 뒤 추가로 다시 보낼 수 있는 최대 횟수 (기획서 7장: 2회)
 * @param initialBackoff 첫 재시도 전 대기 시간
 * @param multiplier 재시도마다 대기 시간을 곱하는 배수 (지수 백오프)
 */
data class RetryPolicy(
    val maxRetries: Int,
    val initialBackoff: Duration,
    val multiplier: Double,
) {
    init {
        require(maxRetries >= 0) { "maxRetries는 0 이상이어야 합니다" }
        require(!initialBackoff.isNegative) { "initialBackoff는 음수일 수 없습니다" }
        require(multiplier >= 1.0) { "multiplier는 1 이상이어야 합니다" }
    }

    /** [retriesSoFar]번 재시도한 뒤 또 시도할 수 있는가. */
    fun shouldRetry(error: LlmErrorType, retriesSoFar: Int): Boolean =
        error.transient && retriesSoFar < maxRetries

    /** [retryNumber]번째(1부터) 재시도 전에 기다릴 시간. 1번째 = initialBackoff, 2번째 = initialBackoff × multiplier … */
    fun backoffBefore(retryNumber: Int): Duration {
        require(retryNumber >= 1) { "retryNumber는 1부터 시작합니다" }
        var millis = initialBackoff.toMillis().toDouble()
        repeat(retryNumber - 1) { millis *= multiplier }
        return Duration.ofMillis(millis.toLong())
    }
}
