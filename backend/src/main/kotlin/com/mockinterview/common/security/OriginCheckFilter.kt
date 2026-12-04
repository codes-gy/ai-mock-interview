package com.mockinterview.common.security

import com.mockinterview.common.error.ErrorCode
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.web.filter.OncePerRequestFilter

/**
 * CSRF 방어 (ADR-003). 상태를 바꾸는 요청(POST, PUT, PATCH, DELETE)의 `Origin`이
 * 허용한 프론트 출처(app.frontend-origin, 쉼표로 여러 개)와 다르면 403 FORBIDDEN.
 * `Origin`이 없는 요청은 브라우저가 보낸 다른 사이트 요청이 아니므로 통과시킨다(서버 간 호출, 테스트 도구).
 */
class OriginCheckFilter(
    allowedOrigins: String,
    private val reject: (HttpServletRequest, HttpServletResponse, ErrorCode) -> Unit,
) : OncePerRequestFilter() {

    private val allowed = allowedOrigins.split(",").map { it.trim().trimEnd('/') }.filter { it.isNotEmpty() }.toSet()

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val origin = request.getHeader("Origin")
        if (request.method in STATE_CHANGING && origin != null && origin.trimEnd('/') !in allowed) {
            reject(request, response, ErrorCode.FORBIDDEN)
            return
        }
        chain.doFilter(request, response)
    }

    companion object {
        private val STATE_CHANGING = setOf("POST", "PUT", "PATCH", "DELETE")
    }
}
