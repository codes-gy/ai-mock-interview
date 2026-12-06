package com.mockinterview.llm.application

import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.domain.RetryPolicy
import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * LLM 정책 값 (기획서 7장). `application.yml`의 `app.llm.*` 한 곳에서만 정한다.
 */
@ConfigurationProperties("app.llm")
data class LlmProperties(
    /** `fake` | `real` (환경변수 `LLM_PROVIDER`) */
    val provider: Provider = Provider.FAKE,
    /** 실제 LLM 키 (환경변수 `ANTHROPIC_API_KEY`). `provider=real`일 때만 필요하다. */
    val apiKey: String? = null,
    /** 실제 API 주소. 비워 두면 SDK 기본값. 테스트에서 로컬 가짜 서버를 가리킬 때만 쓴다. */
    val baseUrl: String? = null,
    val model: String = "claude-opus-5-5",
    /** 호출당 기본 타임아웃 (기획서 7장: 25초). 작업별 [TaskSettings.timeout]이 있으면 그 값을 쓴다. */
    val timeout: Duration = Duration.ofSeconds(25),
    /** 일시적 오류 최대 재시도 횟수 (기획서 7장: 2회) */
    val maxRetries: Int = 2,
    val initialBackoff: Duration = Duration.ofMillis(500),
    val backoffMultiplier: Double = 2.0,
    /** 스키마 검증 실패 시 재요청 횟수 (기획서 7장: 1회) */
    val schemaRetries: Int = 1,
    /** 작업별 설정. 키는 [LlmTaskType.key] */
    val tasks: Map<String, TaskSettings> = emptyMap(),
    val fake: FakeSettings = FakeSettings(),
    val outputGuard: OutputGuardSettings = OutputGuardSettings(),
) {
    enum class Provider { FAKE, REAL }

    data class TaskSettings(
        val effort: LlmEffort = LlmEffort.MEDIUM,
        val maxTokens: Int = 8000,
        /**
         * 이 작업만의 호출당 타임아웃. 비우면 [timeout]. LLM 작업은 백그라운드에서 돌아서(ADR-012)
         * Heroku 30초 응답 제한과 무관하다. 질문과 꼬리 질문 전체를 한 번에 평가하는 채점이 길다.
         */
        val timeout: Duration? = null,
    )

    data class FakeSettings(
        /** 시작할 때 가짜 LLM 시나리오 (환경변수 `LLM_FAKE_SCENARIO`) */
        val scenario: String = "default",
        /** 시나리오 전환 엔드포인트를 연다. E2E에서만 켠다 (환경변수 `LLM_FAKE_CONTROL_ENABLED`) */
        val controlEnabled: Boolean = false,
    )

    data class OutputGuardSettings(
        /**
         * 모든 항목이 만점일 때 항목마다 요구하는 근거(rationale) 최소 글자 수 (REQ-INJ-03).
         * 이보다 짧은 근거가 하나라도 있으면 근거 없는 전 항목 만점으로 보고 다시 채점시킨다.
         */
        val minPerfectRationaleLength: Int = 20,
    )

    init {
        require(timeout > Duration.ZERO && timeout < Duration.ofSeconds(30)) { "app.llm.timeout은 0초보다 크고 30초보다 짧아야 합니다: $timeout" }
        tasks.forEach { (key, settings) ->
            settings.timeout?.let {
                require(it > Duration.ZERO && it <= MAX_TASK_TIMEOUT) { "app.llm.tasks.$key.timeout은 0초보다 크고 3분 이하여야 합니다: $it" }
            }
        }
        require(schemaRetries >= 0) { "app.llm.schema-retries는 0 이상이어야 합니다" }
        require(outputGuard.minPerfectRationaleLength >= 0) { "app.llm.output-guard.min-perfect-rationale-length는 0 이상이어야 합니다" }
    }

    fun settingsFor(task: LlmTaskType): TaskSettings = tasks[task.key] ?: TaskSettings()

    fun timeoutFor(task: LlmTaskType): Duration = settingsFor(task).timeout ?: timeout

    companion object {
        /** 작업별 타임아웃 상한. 재시도까지 더해도 오래 멈춘 작업 복구(5분)가 너무 늦지 않게 둔다 */
        val MAX_TASK_TIMEOUT: Duration = Duration.ofMinutes(3)
    }

    fun retryPolicy() = RetryPolicy(maxRetries, initialBackoff, backoffMultiplier)
}
