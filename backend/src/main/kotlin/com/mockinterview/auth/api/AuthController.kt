package com.mockinterview.auth.api

import com.fasterxml.jackson.annotation.JsonProperty
import com.mockinterview.auth.application.AuthResult
import com.mockinterview.auth.application.AccountService
import com.mockinterview.auth.application.AuthService
import com.mockinterview.auth.application.AuthThrottle
import com.mockinterview.auth.application.CreditBalanceReader
import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.DemoAccountService
import com.mockinterview.auth.application.TokenService
import com.mockinterview.auth.domain.EmailPolicy
import com.mockinterview.auth.domain.PasswordPolicy
import com.mockinterview.auth.domain.Role
import com.mockinterview.auth.domain.User
import io.swagger.v3.oas.annotations.Operation
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.CookieValue
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

data class SignupRequest(
    @field:NotBlank
    @field:Size(max = EmailPolicy.MAX_LENGTH)
    @field:Pattern(regexp = EmailPolicy.PATTERN, message = EmailPolicy.MESSAGE)
    val email: String,
    @field:Size(min = PasswordPolicy.MIN_LENGTH, max = PasswordPolicy.MAX_LENGTH, message = PasswordPolicy.LENGTH_MESSAGE)
    val password: String,
)

data class LoginRequest(
    @field:NotBlank val email: String,
    @field:NotBlank val password: String,
)

data class MeResponse(
    val id: Long,
    val email: String,
    val role: Role,
    /** 공용 데모 계정이면 true (가짜 AI로 동작) */
    @get:JsonProperty("isDemo")
    @param:JsonProperty("isDemo")
    val isDemo: Boolean,
    /** 남은 이용권 (REQ-CRD-01) */
    val creditBalance: Int,
) {
    companion object {
        fun of(user: User, creditBalance: Int) =
            MeResponse(id = user.id, email = user.email, role = user.role, isDemo = user.isDemo, creditBalance = creditBalance)
    }
}

@RestController
@RequestMapping("/api/auth")
class AuthController(
    private val auth: AuthService,
    private val tokens: TokenService,
    private val demo: DemoAccountService,
    private val throttle: AuthThrottle,
    private val clientIp: ClientIpResolver,
    private val cookies: AuthCookies,
    private val credits: CreditBalanceReader,
) {
    @Operation(summary = "가입 (REQ-AUTH-01). 성공하면 로그인 쿠키를 설정한다")
    @PostMapping("/signup")
    @ResponseStatus(HttpStatus.CREATED)
    fun signup(@Valid @RequestBody request: SignupRequest, http: HttpServletRequest, response: HttpServletResponse): MeResponse =
        respond(throttle.signup(clientIp.resolve(http)) { auth.signup(request.email, request.password) }, response) // 429 (REQ-AUTH-06)

    @Operation(summary = "로그인 (REQ-AUTH-02)")
    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest, http: HttpServletRequest, response: HttpServletResponse): MeResponse =
        respond(throttle.login(request.email, clientIp.resolve(http)) { auth.login(request.email, request.password) }, response) // 429 (REQ-AUTH-06)

    @Operation(summary = "데모 계정으로 바로 로그인 (REQ-AUTH-05). DEMO_ACCOUNT_ENABLED가 아니면 404")
    @PostMapping("/demo")
    fun demo(response: HttpServletResponse): MeResponse = respond(demo.login(), response)

    @Operation(summary = "리프레시 토큰으로 액세스 토큰과 리프레시 토큰을 새로 발급 (교체)")
    @PostMapping("/refresh")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun refresh(
        @CookieValue(AuthCookies.REFRESH_TOKEN, required = false) refreshToken: String?,
        response: HttpServletResponse,
    ) {
        cookies.write(response, tokens.refresh(refreshToken))
    }

    @Operation(summary = "로그아웃. 리프레시 토큰을 폐기하고 쿠키를 지운다")
    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun logout(
        @CookieValue(AuthCookies.REFRESH_TOKEN, required = false) refreshToken: String?,
        response: HttpServletResponse,
    ) {
        tokens.revoke(refreshToken)
        cookies.clear(response)
    }

    private fun respond(result: AuthResult, response: HttpServletResponse): MeResponse {
        cookies.write(response, result.tokens)
        return MeResponse.of(result.user, credits.balanceOf(result.user.id))
    }
}

@RestController
@RequestMapping("/api/me")
class MeController(
    private val auth: AuthService,
    private val accounts: AccountService,
    private val credits: CreditBalanceReader,
    private val cookies: AuthCookies,
) {
    @Operation(summary = "내 정보 (REQ-AUTH-02)")
    @GetMapping
    fun me(@AuthenticationPrincipal user: CurrentUser): MeResponse =
        MeResponse.of(auth.me(user.id), credits.balanceOf(user.id))

    @Operation(
        summary = "회원 탈퇴 (REQ-RET-02). 내 데이터를 모두 지우고 이용권 원장은 익명화해 남긴다. 로그인 쿠키도 지운다",
        description = "데모 계정은 403 FORBIDDEN. 탈퇴 뒤에는 같은 쿠키로 어떤 API도 쓸 수 없다",
    )
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun withdraw(@AuthenticationPrincipal user: CurrentUser, response: HttpServletResponse) {
        accounts.withdraw(user)
        cookies.clear(response)
    }
}

data class AdminPingResponse(val status: String)

/** 운영자 전용 경로(`/api/admin` 아래 경로)의 접근 규칙 확인용 최소 엔드포인트 (REQ-AUTH-04) */
@RestController
@RequestMapping("/api/admin")
class AdminPingController {
    @Operation(summary = "운영자 권한 확인 (REQ-AUTH-04)")
    @GetMapping("/ping")
    fun ping() = AdminPingResponse(status = "ok")
}
