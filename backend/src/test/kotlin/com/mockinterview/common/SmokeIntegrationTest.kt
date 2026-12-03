package com.mockinterview.common

import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.test.web.servlet.get
import java.nio.file.Files
import java.nio.file.Path

class SmokeIntegrationTest : IntegrationTest() {

    @Test
    fun `TECH 헬스 체크는 DB 연결을 포함해 UP을 응답한다`() {
        mockMvc.get("/api/health").andExpect {
            status { isOk() }
            jsonPath("$.status") { value("UP") }
            jsonPath("$.components.db.status") { value("UP") }
        }
    }

    @Test
    fun `TECH Flyway 마이그레이션이 적용된다`() {
        val applied = jdbc.queryForObject(
            "SELECT count(*) FROM flyway_schema_history WHERE success = true", Int::class.java,
        )
        (applied!! >= 1) shouldBe true
    }

    @Test
    fun `TECH 시스템 정보는 로그인 없이 조회되고 LLM 모드를 알려 준다`() {
        mockMvc.get("/api/system/info").andExpect {
            status { isOk() }
            jsonPath("$.llmProvider") { value("fake") }
            jsonPath("$.version") { exists() }
        }
    }

    @Test
    fun `TECH 보호된 경로는 401과 Problem Details를 응답한다`() {
        mockMvc.get("/api/interviews").andExpect {
            status { isUnauthorized() }
            content { contentTypeCompatibleWith("application/problem+json") }
            jsonPath("$.code") { value("UNAUTHENTICATED") }
            jsonPath("$.status") { value(401) }
            jsonPath("$.instance") { value("/api/interviews") }
        }
    }

    @Test
    fun `TECH OpenAPI 문서를 생성해 계약 검사용 파일로 저장한다 (ADR-009)`() {
        val json = mockMvc.get("/api/openapi.json").andExpect { status { isOk() } }
            .andReturn().response.contentAsString
        val out = Path.of("build", "openapi", "openapi.json")
        Files.createDirectories(out.parent)
        Files.writeString(out, json)
    }
}
