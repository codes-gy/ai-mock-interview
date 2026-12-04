package com.mockinterview.auth.api

import com.mockinterview.auth.application.ActiveUserChecker
import com.mockinterview.auth.infra.JwtAccessTokenCodec
import jakarta.servlet.FilterChain
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.web.filter.OncePerRequestFilter

/**
 * 액세스 토큰 쿠키를 검증해 로그인 사용자(CurrentUser)를 보안 컨텍스트에 넣는다.
 * 토큰이 없거나 만료, 변조되면 아무것도 하지 않고, 보호된 경로라면 401이 된다(프론트가 refresh 후 재시도).
 * 빈으로 등록하지 않는다: 서블릿 필터로 한 번 더 등록되는 것을 막기 위해 SecurityConfig에서만 만든다.
 */
class AccessTokenAuthenticationFilter(
    private val codec: JwtAccessTokenCodec,
    /** 토큰이 유효해도 탈퇴한 사용자면 인증하지 않는다 (REQ-RET-02: 탈퇴 후 같은 쿠키로 어떤 API도 쓸 수 없음) */
    private val activeUsers: ActiveUserChecker,
) : OncePerRequestFilter() {

    override fun doFilterInternal(request: HttpServletRequest, response: HttpServletResponse, chain: FilterChain) {
        val token = request.cookies?.firstOrNull { it.name == AuthCookies.ACCESS_TOKEN }?.value
        val user = token?.takeIf { it.isNotBlank() }?.let(codec::verify)?.takeIf { activeUsers.isActive(it.id) }
        if (user != null) {
            val authorities = buildList {
                add(SimpleGrantedAuthority("ROLE_USER"))
                if (user.isAdmin) add(SimpleGrantedAuthority("ROLE_ADMIN"))
            }
            SecurityContextHolder.getContext().authentication =
                UsernamePasswordAuthenticationToken.authenticated(user, null, authorities)
        }
        chain.doFilter(request, response)
    }
}
