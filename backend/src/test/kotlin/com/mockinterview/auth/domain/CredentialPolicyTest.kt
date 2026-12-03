package com.mockinterview.auth.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class CredentialPolicyTest {

    @Test
    fun `REQ-AUTH-01 비밀번호 7자는 거부한다`() {
        PasswordPolicy.violation("a".repeat(7)).shouldNotBeNull()
    }

    @Test
    fun `REQ-AUTH-01 비밀번호 8자는 허용한다`() {
        PasswordPolicy.violation("a".repeat(8)).shouldBeNull()
    }

    @Test
    fun `REQ-AUTH-01 비밀번호 72자는 허용하고 73자는 거부한다`() {
        PasswordPolicy.violation("a".repeat(72)).shouldBeNull()
        PasswordPolicy.violation("a".repeat(73)).shouldNotBeNull()
    }

    @Test
    fun `REQ-AUTH-01 BCrypt 한계인 72바이트를 넘는 비밀번호는 글자 수가 72자 이하여도 거부한다`() {
        // 한글은 UTF-8에서 3바이트: 24자 = 72바이트(허용), 25자 = 75바이트(거부)
        PasswordPolicy.violation("가".repeat(24)).shouldBeNull()
        PasswordPolicy.violation("가".repeat(25)).shouldNotBeNull()
    }

    @Test
    fun `REQ-AUTH-01 이메일 형식을 검사한다`() {
        listOf("user@example.com", "a.b+c@sub.example.co.kr").forEach { EmailPolicy.isValid(it) shouldBe true }
        listOf("", "user", "user@", "@example.com", "user@example", "us er@example.com", "user@@example.com")
            .forEach { EmailPolicy.isValid(it) shouldBe false }
    }

    @Test
    fun `REQ-AUTH-01 이메일 254자는 허용하고 255자는 거부한다`() {
        val domain = "@example.com"
        EmailPolicy.isValid("a".repeat(254 - domain.length) + domain) shouldBe true
        EmailPolicy.isValid("a".repeat(255 - domain.length) + domain) shouldBe false
    }

    @Test
    fun `REQ-AUTH-01 이메일은 앞뒤 공백을 지우고 소문자로 정규화한다`() {
        EmailPolicy.normalize("  User@Example.COM ") shouldBe "user@example.com"
    }

    @Test
    fun `REQ-AUTH-04 운영자 이메일 목록에 있으면 ADMIN, 없으면 USER다 (대소문자 무시)`() {
        val admins = listOf("admin@example.com", " Ops@Example.com ")
        Role.forEmail("admin@example.com", admins) shouldBe Role.ADMIN
        Role.forEmail("ops@example.com", admins) shouldBe Role.ADMIN
        Role.forEmail("user@example.com", admins) shouldBe Role.USER
        Role.forEmail("user@example.com", emptyList()) shouldBe Role.USER
    }
}
