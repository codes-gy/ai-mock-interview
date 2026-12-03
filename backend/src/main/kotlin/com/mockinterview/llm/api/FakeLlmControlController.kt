package com.mockinterview.llm.api

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import io.swagger.v3.oas.annotations.Hidden
import jakarta.validation.Valid
import jakarta.validation.constraints.Positive
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.annotation.Order
import org.springframework.http.HttpStatus
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

/**
 * E2E에서 가짜 LLM 시나리오를 바꾸는 엔드포인트. **`LLM_FAKE_CONTROL_ENABLED=true`일 때만 존재한다** (운영은 꺼짐).
 * API 계약(OpenAPI)에는 넣지 않는다.
 *
 * ```
 * curl -X PUT localhost:8080/api/test-support/llm/scenario -H 'Content-Type: application/json' \
 *      -d '{"scenario":"server-error","times":1}'
 * curl -X DELETE localhost:8080/api/test-support/llm/scenario   # default로 되돌림
 * ```
 */
@Hidden
@RestController
@RequestMapping(FakeLlmControlController.PATH)
@ConditionalOnProperty("app.llm.fake.control-enabled", havingValue = "true")
class FakeLlmControlController(private val fake: FakeLlmClient) {

    data class ScenarioRequest(val scenario: String, @field:Positive val times: Int? = null)
    data class ScenarioResponse(val scenario: String)

    @GetMapping
    fun current() = ScenarioResponse(fake.currentScenario().key)

    @PutMapping
    fun change(@Valid @RequestBody request: ScenarioRequest): ScenarioResponse {
        val scenario = try {
            FakeLlmScenario.of(request.scenario)
        } catch (e: IllegalArgumentException) {
            throw BusinessException(ErrorCode.VALIDATION_FAILED, e.message ?: ErrorCode.VALIDATION_FAILED.title)
        }
        fake.useScenario(scenario, request.times)
        return ScenarioResponse(scenario.key)
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun reset() = fake.reset()

    companion object {
        const val PATH = "/api/test-support/llm/scenario"
    }
}

/** 위 엔드포인트만 인증 없이 연다. 기본 보안 설정(SecurityConfig)보다 먼저 검사한다. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty("app.llm.fake.control-enabled", havingValue = "true")
class FakeLlmControlSecurityConfig {
    @Bean
    @Order(0)
    fun fakeLlmControlFilterChain(http: HttpSecurity): SecurityFilterChain {
        http.securityMatcher(FakeLlmControlController.PATH)
            .csrf { it.disable() }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests { it.anyRequest().permitAll() }
        return http.build()
    }
}
