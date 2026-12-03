package com.mockinterview.common.config

import com.mockinterview.common.error.ErrorCode
import com.mockinterview.common.error.GlobalExceptionHandler
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import tools.jackson.databind.json.JsonMapper

/**
 * 뼈대 단계의 보안 설정. 인증(JWT 쿠키)은 AUTH 모듈 Issue에서 추가한다.
 * 공개 경로 외에는 모두 401 Problem Details로 응답한다.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    fun securityFilterChain(http: HttpSecurity, jsonMapper: JsonMapper): SecurityFilterChain {
        http
            .csrf { it.disable() } // 같은 출처 프록시 + SameSite 쿠키 + Origin 검사로 대체 (ADR-003)
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .authorizeHttpRequests {
                it.requestMatchers(*PUBLIC_PATHS).permitAll()
                it.anyRequest().authenticated()
            }
            .exceptionHandling {
                it.authenticationEntryPoint { request, response, _ ->
                    val body = GlobalExceptionHandler.problemDetail(
                        ErrorCode.UNAUTHENTICATED, ErrorCode.UNAUTHENTICATED.title, request.requestURI,
                    )
                    response.status = ErrorCode.UNAUTHENTICATED.status.value()
                    response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
                    response.characterEncoding = "UTF-8"
                    jsonMapper.writeValue(response.outputStream, body)
                }
            }
        return http.build()
    }

    companion object {
        val PUBLIC_PATHS = arrayOf(
            "/api/health", "/api/health/**",
            "/api/system/info",
            "/api/docs", "/api/docs/**", "/api/openapi.json", "/api/openapi.json/**",
            "/swagger-ui/**",
            "/error",
        )
    }
}
