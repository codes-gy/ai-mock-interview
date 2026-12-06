package com.mockinterview.llm.infra

import com.anthropic.client.AnthropicClient
import com.anthropic.client.okhttp.AnthropicOkHttpClient
import com.anthropic.core.JsonValue
import com.anthropic.core.RequestOptions
import com.anthropic.errors.AnthropicIoException
import com.anthropic.errors.AnthropicServiceException
import com.anthropic.models.beta.AnthropicBeta
import com.anthropic.models.beta.messages.BetaJsonOutputFormat
import com.anthropic.models.beta.messages.BetaMessage
import com.anthropic.models.beta.messages.BetaOutputConfig
import com.anthropic.models.beta.messages.BetaStopReason
import com.anthropic.models.beta.messages.MessageCreateParams
import com.mockinterview.llm.application.LlmClient
import com.mockinterview.llm.application.LlmClientException
import com.mockinterview.llm.application.LlmRequest
import com.mockinterview.llm.application.LlmResponse
import com.mockinterview.llm.domain.LlmErrorType
import java.io.InterruptedIOException
import java.time.Duration

/**
 * 실제 LLM: Claude API (`LLM_PROVIDER=real`). 공식 Java SDK(`com.anthropic:anthropic-java`)를 쓴다.
 *
 * - 모델: `app.llm.model` (기본 `claude-opus-5-5`)
 * - 사고: `thinking`을 보내지 않는다 (이 모델은 기본이 adaptive이고, `disabled`, `budget_tokens`는 400).
 *   깊이는 작업별 `output_config.effort`로 **명시적으로** 정한다 (이 모델의 기본값은 medium).
 * - 출력: 구조화된 출력(`output_config.format` JSON 스키마). 받은 뒤에도 게이트웨이가 우리 스키마로 다시 검증한다.
 *   강제 `tool_choice`(any/tool)는 이 모델에서 400이므로 쓰지 않는다.
 * - 거절: 서버 측 폴백(`fallbacks: "default"`, beta `server-side-fallback-2026-07-01`)을 켠다.
 *   폴백까지 거절하면 `stop_reason: refusal`, [LlmErrorType.REFUSAL] (재시도 안 함).
 * - `max_tokens`로 잘린 응답은 [LlmErrorType.TRUNCATED] (재시도 안 함).
 * - 타임아웃: 생성자 값이 기본이고, 요청에 작업별 타임아웃이 실려 있으면 그 값으로 덮는다.
 * - 재시도: SDK 재시도는 0으로 끈다. 게이트웨이가 REQ-LLM-02 규칙으로 재시도한다 (이중 재시도 방지).
 *
 * `llm` 패키지 밖에서 참조할 수 없다 (ArchUnit, ADR-004).
 */
class ClaudeLlmClient(
    apiKey: String,
    private val model: String,
    timeout: Duration,
    baseUrl: String? = null,
) : LlmClient {

    override val provider = "claude"

    private val client: AnthropicClient = AnthropicOkHttpClient.builder()
        .apiKey(apiKey)
        .apply { if (!baseUrl.isNullOrBlank()) baseUrl(baseUrl) }
        .timeout(timeout)
        .maxRetries(0)
        .build()

    override fun complete(request: LlmRequest): LlmResponse {
        val message = try {
            val options = request.timeout?.let { RequestOptions.builder().timeout(it).build() } ?: RequestOptions.none()
            client.beta().messages().create(toParams(request), options)
        } catch (e: AnthropicServiceException) {
            throw LlmClientException(classify(e.statusCode()), "Claude API 오류 status=${e.statusCode()} type=${e.errorType().orElse(null)}", e)
        } catch (e: AnthropicIoException) {
            throw LlmClientException(if (isTimeout(e)) LlmErrorType.TIMEOUT else LlmErrorType.NETWORK_ERROR, "Claude API 연결 오류", e)
        }
        return toResponse(message)
    }

    internal fun toParams(request: LlmRequest): MessageCreateParams = MessageCreateParams.builder()
        .model(model)
        .maxTokens(request.maxTokens.toLong())
        .system(request.systemPrompt)
        .addUserMessage(request.userPrompt)
        .outputConfig(
            BetaOutputConfig.builder()
                .effort(BetaOutputConfig.Effort.of(request.effort.wireValue))
                .format(
                    BetaJsonOutputFormat.builder()
                        .schema(
                            BetaJsonOutputFormat.Schema.builder()
                                .putAllAdditionalProperties(request.outputSchema.mapValues { JsonValue.from(it.value) })
                                .build(),
                        )
                        .build(),
                )
                .build(),
        )
        .fallbacksDefault()
        .addBeta(AnthropicBeta.SERVER_SIDE_FALLBACK_2026_07_01)
        .build()

    private fun toResponse(message: BetaMessage): LlmResponse {
        val inputTokens = message.usage().inputTokens().toInt()
        val outputTokens = message.usage().outputTokens().toInt()
        when (message.stopReason().orElse(null)) {
            BetaStopReason.REFUSAL -> throw LlmClientException(
                LlmErrorType.REFUSAL, "Claude가 요청을 거절했습니다", inputTokens = inputTokens, outputTokens = outputTokens,
            )
            BetaStopReason.MAX_TOKENS -> throw LlmClientException(
                LlmErrorType.TRUNCATED, "max_tokens에 걸려 출력이 잘렸습니다", inputTokens = inputTokens, outputTokens = outputTokens,
            )
            else -> Unit
        }
        val text = message.content().mapNotNull { block -> block.text().orElse(null)?.text() }.joinToString("")
        return LlmResponse(text, inputTokens, outputTokens, message.model().asString())
    }

    private fun classify(status: Int): LlmErrorType = when {
        status == 429 -> LlmErrorType.RATE_LIMITED
        status >= 500 -> LlmErrorType.SERVER_ERROR
        else -> LlmErrorType.CLIENT_ERROR
    }

    private fun isTimeout(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.any { it is InterruptedIOException }
}
