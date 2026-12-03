package com.mockinterview.llm

import com.mockinterview.llm.api.FakeLlmControlController
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.TestPropertySource
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put

/** E2E용 시나리오 전환 엔드포인트. `app.llm.fake.control-enabled=true`일 때만 열린다. */
@TestPropertySource(properties = ["app.llm.fake.control-enabled=true"])
class FakeLlmControlIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient

    @AfterEach
    fun resetFake() = fake.reset()

    @Test
    fun `TECH E2E는 인증 없이 엔드포인트로 가짜 LLM 시나리오를 바꾸고 되돌릴 수 있다`() {
        mockMvc.put(FakeLlmControlController.PATH) {
            contentType = MediaType.APPLICATION_JSON
            content = """{"scenario":"server-error","times":2}"""
        }.andExpect {
            status { isOk() }
            jsonPath("$.scenario") { value("server-error") }
        }
        fake.currentScenario() shouldBe FakeLlmScenario.SERVER_ERROR

        mockMvc.get(FakeLlmControlController.PATH).andExpect { jsonPath("$.scenario") { value("server-error") } }

        mockMvc.delete(FakeLlmControlController.PATH).andExpect { status { isNoContent() } }
        fake.currentScenario() shouldBe FakeLlmScenario.DEFAULT
    }

    @Test
    fun `TECH 모르는 시나리오 이름은 400 VALIDATION_FAILED`() {
        mockMvc.put(FakeLlmControlController.PATH) {
            contentType = MediaType.APPLICATION_JSON
            content = """{"scenario":"explode"}"""
        }.andExpect {
            status { isBadRequest() }
            jsonPath("$.code") { value("VALIDATION_FAILED") }
        }
    }

    @Test
    fun `TECH 시나리오 엔드포인트는 OpenAPI 계약에 나오지 않는다`() {
        mockMvc.get("/api/openapi.json").andExpect {
            status { isOk() }
            content { string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("test-support"))) }
        }
    }
}

/** 기본 설정에서는 엔드포인트가 없다 (운영 노출 방지). */
class FakeLlmControlDisabledIntegrationTest : IntegrationTest() {
    @Test
    fun `TECH 시나리오 엔드포인트는 기본 설정에서 열리지 않는다`() {
        mockMvc.put(FakeLlmControlController.PATH) {
            contentType = MediaType.APPLICATION_JSON
            content = """{"scenario":"timeout"}"""
        }.andExpect { status { isUnauthorized() } }
    }
}
