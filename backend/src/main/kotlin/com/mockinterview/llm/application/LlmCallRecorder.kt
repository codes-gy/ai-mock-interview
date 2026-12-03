package com.mockinterview.llm.application

import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.domain.LlmErrorType
import java.time.Instant

/**
 * 호출 기록 (REQ-LLM-05). 공급자를 한 번 부를 때마다 한 행.
 * **프롬프트와 응답 본문은 기록하지 않는다** (REQ-PII-07). 필요한 지표만 남긴다.
 */
data class LlmCallRecord(
    val task: LlmTaskType,
    val promptVersion: String,
    val provider: String,
    val model: String?,
    val inputTokens: Int,
    val outputTokens: Int,
    val latencyMs: Long,
    val success: Boolean,
    val errorType: LlmErrorType?,
    val createdAt: Instant,
)

fun interface LlmCallRecorder {
    /** 기록 실패가 LLM 작업을 실패시키지 않도록 구현은 예외를 삼킨다. */
    fun record(record: LlmCallRecord)
}

/** 재시도 사이 대기. 테스트는 실제로 기다리지 않는 구현을 넣는다. */
fun interface Sleeper {
    fun sleep(millis: Long)

    companion object {
        val THREAD = Sleeper { Thread.sleep(it) }
    }
}
