package com.mockinterview.common.config

import com.mockinterview.auth.api.AccessTokenAuthenticationFilter
import com.mockinterview.auth.application.ActiveUserChecker
import com.mockinterview.auth.infra.JwtAccessTokenCodec
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.common.error.GlobalExceptionHandler
import com.mockinterview.common.security.OriginCheckFilter
import jakarta.servlet.DispatcherType
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.MediaType
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import tools.jackson.databind.json.JsonMapper

/**
 * 보안 설정 (ADR-003).
 * - 인증: 액세스 토큰(JWT) HttpOnly 쿠키. 세션을 만들지 않는다.
 * - CSRF: 같은 출처 프록시 + SameSite=Lax 쿠키 + Origin 검사로 대체
 * - 공개 경로 외에는 로그인이 필요하고(401), `/api/admin` 아래 경로는 ADMIN만(403) 호출할 수 있다.
 */
@Configuration(proxyBeanMethods = false)
class SecurityConfig {

    @Bean
    fun securityFilterChain(
        http: HttpSecurity,
        jsonMapper: JsonMapper,
        accessTokens: JwtAccessTokenCodec,
        activeUsers: ActiveUserChecker,
        @Value("\${app.frontend-origin}") frontendOrigin: String,
    ): SecurityFilterChain {
        val writeProblem = { request: HttpServletRequest, response: HttpServletResponse, code: ErrorCode ->
            val body = GlobalExceptionHandler.problemDetail(code, code.title, request.requestURI)
            response.status = code.status.value()
            response.contentType = MediaType.APPLICATION_PROBLEM_JSON_VALUE
            response.characterEncoding = "UTF-8"
            jsonMapper.writeValue(response.outputStream, body)
        }
        val originCheck = OriginCheckFilter(frontendOrigin, writeProblem)

        http
            .csrf { it.disable() }
            // 이력서 원본 PDF를 이력서 화면 안에 띄운다(REQ-RES-05). 같은 사이트의 프레임만 허용하고 다른 사이트가 감싸는 것은 막는다
            .headers { headers -> headers.frameOptions { it.sameOrigin() } }
            .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
            .addFilterBefore(originCheck, UsernamePasswordAuthenticationFilter::class.java)
            .addFilterAfter(AccessTokenAuthenticationFilter(accessTokens, activeUsers), OriginCheckFilter::class.java)
            .authorizeHttpRequests {
                // SSE 등 비동기 응답이 끝날 때의 재디스패치는 이미 인증을 통과한 요청이다 (ADR-012)
                it.dispatcherTypeMatchers(DispatcherType.ASYNC).permitAll()
                it.requestMatchers(*PUBLIC_PATHS).permitAll()
                it.requestMatchers(ADMIN_PATHS).hasRole("ADMIN")
                it.anyRequest().authenticated()
            }
            .exceptionHandling {
                it.authenticationEntryPoint { request, response, _ -> writeProblem(request, response, ErrorCode.UNAUTHENTICATED) }
                it.accessDeniedHandler { request, response, _ -> writeProblem(request, response, ErrorCode.FORBIDDEN) }
            }
        return http.build()
    }

    companion object {
        val PUBLIC_PATHS = arrayOf(
            "/api/health", "/api/health/**",
            "/api/system/info",
            "/api/public/**", // 공유 리포트 열람 (REQ-SHR-02, 토큰으로만 접근)
            "/api/auth/signup", "/api/auth/login", "/api/auth/demo", "/api/auth/refresh", "/api/auth/logout",
            "/api/docs", "/api/docs/**", "/api/openapi.json", "/api/openapi.json/**",
            "/swagger-ui/**",
            "/error",
        )
        const val ADMIN_PATHS = "/api/admin/**"
    }
}
