package com.mockinterview.auth.application

import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * 리소스 모듈(면접, 이력서, 리포트)이 쓸 소유권 검사(`ownedBy`)를 실제 요청 경로에서 검증한다.
 * 테스트 전용 컨트롤러는 이 테스트 클래스 안에만 있어 운영 API 문서에 나타나지 않는다.
 */
@Import(OwnershipIntegrationTest.Config::class)
class OwnershipIntegrationTest : IntegrationTest() {

    @Test
    fun `REQ-AUTH-03 타인의 리소스를 조회하거나 수정하면 존재하지 않는 리소스와 같은 404를 받는다`() {
        val owner = mockMvc.signupSession("owner@example.com")
        val other = mockMvc.signupSession("other@example.com")
        val id = mockMvc.post("/api/test-owned") { cookie(owner.accessCookie) }.andReturn().response.contentAsString

        mockMvc.get("/api/test-owned/$id") { cookie(owner.accessCookie) }.andExpect { status { isOk() } }

        val ofOther = mockMvc.get("/api/test-owned/$id") { cookie(other.accessCookie) }
            .andExpect { status { isNotFound() }; jsonPath("$.code") { value("NOT_FOUND") } }
            .andReturn().response.contentAsString
        mockMvc.put("/api/test-owned/$id") { cookie(other.accessCookie) }
            .andExpect { status { isNotFound() } }
        val missing = mockMvc.get("/api/test-owned/999999") { cookie(other.accessCookie) }
            .andExpect { status { isNotFound() } }.andReturn().response.contentAsString

        // 본문으로도 "있지만 남의 것"과 "없음"을 구별할 수 없다 (instance 경로만 다름)
        ofOther.replace("/$id", "/X") shouldBe missing.replace("/999999", "/X")
    }

    @TestConfiguration(proxyBeanMethods = false)
    class Config {
        @Bean
        fun testOwnedController() = TestOwnedController()
    }

    @RestController
    @RequestMapping("/api/test-owned")
    class TestOwnedController {
        private data class Owned(val id: Long, val ownerId: Long)

        private val store = ConcurrentHashMap<Long, Owned>()
        private val seq = AtomicLong()

        @PostMapping
        fun create(@AuthenticationPrincipal user: CurrentUser): Long {
            val owned = Owned(seq.incrementAndGet(), user.id)
            store[owned.id] = owned
            return owned.id
        }

        @GetMapping("/{id}")
        fun get(@PathVariable id: Long, @AuthenticationPrincipal user: CurrentUser) =
            store[id].ownedBy(user) { it.ownerId }.id

        @PutMapping("/{id}")
        fun update(@PathVariable id: Long, @AuthenticationPrincipal user: CurrentUser) =
            store[id].ownedBy(user) { it.ownerId }.id
    }
}
