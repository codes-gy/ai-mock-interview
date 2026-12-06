package com.mockinterview.llm.application

import com.mockinterview.llm.application.pipeline.LlmInputFilter
import com.mockinterview.llm.application.pipeline.LlmOutputFilter
import com.mockinterview.llm.application.pipeline.OutputVerdict
import com.mockinterview.llm.application.task.LlmTask
import com.mockinterview.llm.application.task.PromptBuilder
import com.mockinterview.llm.domain.LlmErrorType
import org.slf4j.LoggerFactory
import tools.jackson.core.JacksonException
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * **유일한 LLM 호출 입구** (ADR-004). 모든 작업은 아래 순서를 반드시 거친다 (아키텍처 설계서 3.3절).
 *
 * 1. 입력 필터: 마스킹(#5), 인젝션 방어(#6)
 * 2. 프롬프트 구성: 버전이 붙은 템플릿, 사용자 텍스트는 데이터 영역에만
 * 3. 클라이언트 호출: 일시적 오류만 최대 [LlmProperties.maxRetries]회 재시도, 지수 백오프 (REQ-LLM-02)
 * 4. 스키마 검증: 실패하면 [LlmProperties.schemaRetries]회 재요청 (REQ-LLM-03)
 * 5. 출력 필터: 점수 이상, 프롬프트 유출(#6). 거부도 재요청 대상. 그 전에 AI 문장 필드에서 문구 규칙 위반 문자를 정리한다(#87)
 * 6. 호출 기록: 공급자를 부를 때마다 한 행 (REQ-LLM-05)
 *
 * 끝내 실패하면 [LlmUnavailableException]을 던진다. 호출한 모듈이 보상(면접 FAILED, 환불)을 맡는다.
 */
class LlmGateway(
    private val properties: LlmProperties,
    private val clients: LlmClientSelector,
    inputFilters: List<LlmInputFilter>,
    outputFilters: List<LlmOutputFilter>,
    private val recorder: LlmCallRecorder,
    private val clock: Clock,
    private val jsonMapper: JsonMapper,
    private val sleeper: Sleeper = Sleeper.THREAD,
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val inputFilters = inputFilters.sortedBy { it.order }
    private val outputFilters = outputFilters.sortedBy { it.order }
    private val retryPolicy = properties.retryPolicy()

    fun <I : Any, O : Any> execute(task: LlmTask<I, O>, input: I, context: LlmCallContext): O {
        val data = inputFilters.fold(task.userData(input)) { acc, filter -> filter.filter(task.type, acc, context) }
        val settings = properties.settingsFor(task.type)
        val request = LlmRequest(
            task = task.type,
            promptVersion = task.promptVersion,
            systemPrompt = PromptBuilder.systemPrompt(task),
            userPrompt = PromptBuilder.userPrompt(task.parameters(input), data),
            outputSchema = task.outputSchema.toJsonSchema(),
            effort = settings.effort,
            maxTokens = settings.maxTokens,
            parameters = task.parameters(input),
            timeout = properties.timeoutFor(task.type),
        )
        val client = clients.select(context)

        var lastFailure = LlmErrorType.SCHEMA_INVALID
        repeat(1 + properties.schemaRetries) { attempt ->
            val (response, latencyMs) = callWithRetry(client, request)
            val result = interpret(task, input, response.text, context)
            record(client, request, response.model, response.inputTokens, response.outputTokens, latencyMs, result.failure)
            if (result.output != null) return result.output
            lastFailure = result.failure!!
            log.warn("LLM 출력 거부 task={} attempt={} reason={} detail={}", task.type, attempt + 1, result.failure, result.detail)
        }
        throw LlmUnavailableException(task.type, lastFailure)
    }

    private fun callWithRetry(client: LlmClient, request: LlmRequest): Pair<LlmResponse, Long> {
        var retries = 0
        while (true) {
            val startedAt = clock.millis()
            try {
                val response = client.complete(request)
                return response to (clock.millis() - startedAt)
            } catch (e: Exception) {
                val failure = e as? LlmClientException
                    ?: LlmClientException(LlmErrorType.UNKNOWN, "예상하지 못한 클라이언트 오류", e)
                record(client, request, null, failure.inputTokens, failure.outputTokens, clock.millis() - startedAt, failure.type)
                if (!retryPolicy.shouldRetry(failure.type, retries)) {
                    log.warn("LLM 호출 최종 실패 task={} type={} retries={}", request.task, failure.type, retries)
                    throw LlmUnavailableException(request.task, failure.type, failure)
                }
                retries++
                sleeper.sleep(retryPolicy.backoffBefore(retries).toMillis())
            }
        }
    }

    private class Interpretation<O>(val output: O?, val failure: LlmErrorType?, val detail: String?)

    private fun <I : Any, O : Any> interpret(task: LlmTask<I, O>, input: I, text: String, context: LlmCallContext): Interpretation<O> {
        val json = try {
            jsonMapper.readTree(text)
        } catch (e: JacksonException) {
            return Interpretation(null, LlmErrorType.SCHEMA_INVALID, "JSON이 아님")
        }
        val schemaErrors = task.outputSchema.validate(json)
        if (schemaErrors.isNotEmpty()) return Interpretation(null, LlmErrorType.SCHEMA_INVALID, schemaErrors.take(5).joinToString())
        // 화면 문구 규칙 정리를 중복, 일관성 검사보다 먼저 한다 (Issue #87)
        val output = task.withPlainText(task.toOutput(json))
        val consistency = task.consistencyErrors(input, output)
        if (consistency.isNotEmpty()) return Interpretation(null, LlmErrorType.SCHEMA_INVALID, consistency.take(5).joinToString())
        for (filter in outputFilters) {
            val verdict = filter.inspect(task.type, output, text, context)
            if (verdict is OutputVerdict.Reject) return Interpretation(null, LlmErrorType.OUTPUT_REJECTED, verdict.reason)
        }
        return Interpretation(output, null, null)
    }

    private fun record(
        client: LlmClient, request: LlmRequest, model: String?,
        inputTokens: Int, outputTokens: Int, latencyMs: Long, failure: LlmErrorType?,
    ) {
        try {
            recorder.record(
                LlmCallRecord(
                    task = request.task,
                    promptVersion = request.promptVersion,
                    provider = client.provider,
                    model = model,
                    inputTokens = inputTokens,
                    outputTokens = outputTokens,
                    latencyMs = latencyMs,
                    success = failure == null,
                    errorType = failure,
                    createdAt = clock.instant(),
                ),
            )
        } catch (e: Exception) {
            log.warn("LLM 호출 기록 실패 task={}", request.task, e)
        }
    }
}

/**
 * 호출마다 쓸 클라이언트를 고른다 (REQ-LLM-01).
 * `provider=fake`면 항상 가짜, `real`이어도 [LlmCallContext.forceFake]면 가짜(데모 계정).
 */
class LlmClientSelector(
    private val fake: LlmClient,
    private val real: LlmClient?,
) {
    fun select(context: LlmCallContext): LlmClient =
        if (context.forceFake || real == null) fake else real
}
