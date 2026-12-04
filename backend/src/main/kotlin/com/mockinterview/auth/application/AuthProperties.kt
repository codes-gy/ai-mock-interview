package com.mockinterview.auth.application

import jakarta.validation.constraints.Size
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.validation.annotation.Validated
import java.time.Duration

/** 인증 정책 값. 설정 한 곳(application.yml의 app.auth)에서 관리한다. (ADR-003) */
@Validated
@ConfigurationProperties("app.auth")
data class AuthProperties(
    /** JWT 서명 키 (환경변수 JWT_SECRET). 비어 있거나 짧으면 앱이 시작되지 않는다. */
    @field:Size(min = 32, message = "JWT_SECRET은 32자 이상이어야 합니다")
    val jwtSecret: String,
    val accessTokenTtl: Duration = Duration.ofMinutes(15),
    val refreshTokenTtl: Duration = Duration.ofDays(14),
    /**
     * 교체된 리프레시 토큰을 다시 받아 주는 유예 시간 (Issue #31). 같은 브라우저의 여러 탭이 동시에 갱신해도
     * 재사용 탐지로 모두 로그아웃되지 않게 한다. 이 시간이 지나 다시 오면 탈취로 본다.
     */
    val refreshReuseGrace: Duration = Duration.ofSeconds(10),
    /** 쿠키 Secure 속성. 로컬 http 개발(local 프로필)에서만 끈다. */
    val cookieSecure: Boolean = true,
    /** 이 이메일로 가입, 로그인한 사용자는 ADMIN (환경변수 ADMIN_EMAILS, 쉼표 구분) */
    val adminEmails: List<String> = emptyList(),
)

/** 공용 데모 계정 (REQ-AUTH-05). 환경변수 DEMO_ACCOUNT_ENABLED=true일 때만 동작한다. */
@ConfigurationProperties("app.demo")
data class DemoProperties(
    val enabled: Boolean = false,
    val email: String = "demo@mock-interview.app",
)

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AuthProperties::class, DemoProperties::class)
class AuthConfig
