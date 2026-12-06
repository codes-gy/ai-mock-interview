package com.mockinterview.llm.application

import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.domain.LlmErrorType
import java.time.Duration

/**
 * LLM 공급자 추상화 (REQ-LLM-01). 구현은 가짜(`FakeLlmClient`)와 실제(`ClaudeLlmClient`) 두 가지다.
 *
 * **`LlmGateway` 밖에서 직접 호출하지 않는다** (ADR-004). 마스킹, 인젝션 방어, 스키마 검증, 기록을 건너뛰게 된다.
 * 구현은 재시도하지 않는다. 재시도는 게이트웨이가 한 곳에서 담당한다 (이중 재시도 방지).
 */
interface LlmClient {
    /** `llm_call_logs.provider`에 기록되는 이름 (`fake`, `claude`) */
    val provider: String

    /**
     * 한 번 호출한다. 실패하면 [LlmClientException]을 던진다.
     * 응답 본문이 스키마에 맞는지는 확인하지 않는다 (게이트웨이가 검증).
     */
    fun complete(request: LlmRequest): LlmResponse
}

/**
 * 게이트웨이가 구성을 마친 요청. 사용자 입력은 이미 입력 필터(마스킹, 인젝션 방어)를 통과했다.
 *
 * @property parameters 사용자 텍스트가 아닌 작업 매개변수(질문 수, 역량 이름 등).
 *   실제 클라이언트는 이미 [userPrompt]에 들어 있으므로 쓰지 않고, 가짜 LLM이 결정적인 응답을 만들 때 쓴다.
 */
data class LlmRequest(
    val task: LlmTaskType,
    val promptVersion: String,
    val systemPrompt: String,
    val userPrompt: String,
    val outputSchema: Map<String, Any?>,
    val effort: LlmEffort,
    val maxTokens: Int,
    val parameters: Map<String, Any?> = emptyMap(),
    /** 이 호출의 타임아웃. 비우면 클라이언트 기본값 */
    val timeout: Duration? = null,
)

data class LlmResponse(
    /** 모델이 낸 텍스트 (구조화된 출력이면 JSON 문자열) */
    val text: String,
    val inputTokens: Int,
    val outputTokens: Int,
    /** 실제로 응답한 모델 (서버 측 폴백이 일어나면 요청한 모델과 다를 수 있다) */
    val model: String?,
)

/** 클라이언트 한 번 호출의 실패. [type]으로 재시도 여부를 정한다. */
class LlmClientException(
    val type: LlmErrorType,
    message: String,
    cause: Throwable? = null,
    /** 실패했어도 과금된 토큰 (거절, 잘림) */
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
) : RuntimeException(message, cause)

/** 공급자에 보내는 사고 깊이 (`output_config.effort`). */
enum class LlmEffort(val wireValue: String) {
    LOW("low"), MEDIUM("medium"), HIGH("high"), XHIGH("xhigh"), MAX("max"),
}
