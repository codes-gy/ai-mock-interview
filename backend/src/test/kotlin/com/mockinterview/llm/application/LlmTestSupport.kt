package com.mockinterview.llm.application

import com.mockinterview.llm.domain.LlmErrorType

/** 미리 정한 순서대로 응답하거나 실패하는 클라이언트. 호출마다 [onCall]이 먼저 실행된다. */
class ScriptedLlmClient(
    vararg steps: Step,
    private val onCall: (LlmRequest) -> Unit = {},
) : LlmClient {
    sealed interface Step
    data class Reply(val text: String, val inputTokens: Int = 10, val outputTokens: Int = 20) : Step
    data class Fail(val type: LlmErrorType) : Step

    override val provider = "scripted"
    private val remaining = ArrayDeque(steps.toList())
    val requests = mutableListOf<LlmRequest>()

    override fun complete(request: LlmRequest): LlmResponse {
        requests += request
        onCall(request)
        return when (val step = remaining.removeFirstOrNull() ?: error("준비한 응답보다 많이 호출되었습니다: ${requests.size}번째")) {
            is Reply -> LlmResponse(step.text, step.inputTokens, step.outputTokens, "scripted-model")
            is Fail -> throw LlmClientException(step.type, "scripted ${step.type}")
        }
    }
}

class InMemoryRecorder : LlmCallRecorder {
    val records = mutableListOf<LlmCallRecord>()
    override fun record(record: LlmCallRecord) {
        records += record
    }
}

class RecordingSleeper : Sleeper {
    val sleeps = mutableListOf<Long>()
    override fun sleep(millis: Long) {
        sleeps += millis
    }
}

/** 채점 작업의 올바른 응답 (질문 [count]개). */
fun validScoringJson(count: Int = 1, score: Int = 4) =
    """{"scores":[${(1..count).joinToString(",") { """{"questionNumber":$it,"score":$score,"rationale":"근거","feedback":"피드백","improvedAnswer":"예시"}""" }}],"strengths":["강점"],"weaknesses":[]}"""

