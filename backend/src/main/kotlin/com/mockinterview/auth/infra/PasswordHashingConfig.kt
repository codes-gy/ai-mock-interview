package com.mockinterview.auth.infra

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder
import org.springframework.security.crypto.password.PasswordEncoder

/** 비밀번호는 BCrypt 해시로만 저장한다 (기획서 9장 보안). */
@Configuration(proxyBeanMethods = false)
class PasswordHashingConfig {
    @Bean
    fun passwordEncoder(): PasswordEncoder = BCryptPasswordEncoder()
}
