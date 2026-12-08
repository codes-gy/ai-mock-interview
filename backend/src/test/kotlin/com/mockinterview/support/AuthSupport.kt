package com.mockinterview.support

import jakarta.servlet.http.Cookie
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post

/** 통합 테스트에서 로그인 상태를 만드는 도구. 비밀번호는 형식만 맞춘 가짜 값이다. */
object AuthSupport {
    const val ACCESS_COOKIE = "access_token"
    const val REFRESH_COOKIE = "refresh_token"
    const val PASSWORD = "password-1234"
    const val ADMIN_EMAIL = "admin@example.com"

    /** 로그인 결과: 다음 요청에 붙일 쿠키 */
    data class Session(val access: String, val refresh: String) {
        val accessCookie get() = Cookie(ACCESS_COOKIE, access)
        val refreshCookie get() = Cookie(REFRESH_COOKIE, refresh)
    }

    fun MockMvc.signup(email: String, password: String = PASSWORD): MockHttpServletResponse =
        post("/api/auth/signup") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$email","password":"$password"}"""
        }.andReturn().response

    fun MockMvc.login(email: String, password: String = PASSWORD): MockHttpServletResponse =
        post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = """{"email":"$email","password":"$password"}"""
        }.andReturn().response

    fun MockMvc.signupSession(email: String, password: String = PASSWORD): Session {
        val response = signup(email, password)
        check(response.status == 201) { "가입 실패: ${response.status} ${response.contentAsString}" }
        return response.session()
    }

    /** 공용 데모 계정으로 로그인한다 (DEMO_ACCOUNT_ENABLED) */
    fun MockMvc.demoSession(): Session {
        val response = post("/api/auth/demo").andReturn().response
        check(response.status == 200) { "데모 로그인 실패: ${response.status} ${response.contentAsString}" }
        return response.session()
    }

    fun MockHttpServletResponse.session() = Session(
        access = requireNotNull(getCookie(ACCESS_COOKIE)?.value) { "액세스 쿠키 없음" },
        refresh = requireNotNull(getCookie(REFRESH_COOKIE)?.value) { "리프레시 쿠키 없음" },
    )

    fun MockHttpServletResponse.setCookieHeader(name: String): String =
        getHeaders(HttpHeaders.SET_COOKIE).single { it.startsWith("$name=") }
}
