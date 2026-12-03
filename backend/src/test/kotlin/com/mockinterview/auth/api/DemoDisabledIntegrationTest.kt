package com.mockinterview.auth.api

import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.post

@TestPropertySource(properties = ["app.demo.enabled=false"])
class DemoDisabledIntegrationTest : IntegrationTest() {

    @Test
    fun `REQ-AUTH-05 데모 로그인이 꺼져 있으면 404이고 데모 계정을 만들지 않는다`() {
        mockMvc.post("/api/auth/demo").andExpect {
            status { isNotFound() }
            jsonPath("$.code") { value("NOT_FOUND") }
        }
        jdbc.queryForObject("SELECT count(*) FROM users WHERE is_demo", Int::class.java) shouldBe 0
    }
}
