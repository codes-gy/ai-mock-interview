package com.mockinterview.auth.api

import com.mockinterview.auth.application.AuthProperties
import com.mockinterview.auth.application.IssuedTokens
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component
import java.time.Duration

/**
 * 인증 쿠키. 모두 `HttpOnly; Secure; SameSite=Lax`이며 자바스크립트는 토큰에 접근하지 않는다. (ADR-003)
 * - 액세스 토큰: Path=/ (모든 API 요청에 전송)
 * - 리프레시 토큰: Path=/api/auth (갱신, 로그아웃 요청에만 전송)
 */
@Component
class AuthCookies(private val props: AuthProperties) {

    fun write(response: HttpServletResponse, tokens: IssuedTokens) {
        add(response, ACCESS_TOKEN, tokens.accessToken, ACCESS_PATH, props.accessTokenTtl)
        add(response, REFRESH_TOKEN, tokens.refreshToken, REFRESH_PATH, props.refreshTokenTtl)
    }

    fun clear(response: HttpServletResponse) {
        add(response, ACCESS_TOKEN, "", ACCESS_PATH, Duration.ZERO)
        add(response, REFRESH_TOKEN, "", REFRESH_PATH, Duration.ZERO)
    }

    private fun add(response: HttpServletResponse, name: String, value: String, path: String, maxAge: Duration) {
        val cookie = ResponseCookie.from(name, value)
            .httpOnly(true)
            .secure(props.cookieSecure)
            .sameSite("Lax")
            .path(path)
            .maxAge(maxAge)
            .build()
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString())
    }

    companion object {
        const val ACCESS_TOKEN = "access_token"
        const val REFRESH_TOKEN = "refresh_token"
        const val ACCESS_PATH = "/"
        const val REFRESH_PATH = "/api/auth"
    }
}
