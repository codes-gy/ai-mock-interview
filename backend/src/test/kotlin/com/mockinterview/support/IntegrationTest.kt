package com.mockinterview.support

import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Tag
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.web.servlet.MockMvc
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * 통합 테스트 기반 클래스.
 * - 운영과 같은 PostgreSQL을 Testcontainers로 띄운다 (ADR-011). 컨테이너는 모든 테스트가 공유한다.
 * - 각 테스트 전에 Flyway 이력을 제외한 모든 테이블을 비운다 (테스트 데이터 독립).
 * - 현재 시각은 MutableClock으로 고정한다 (ADR-007).
 * - LLM 작업 실행기는 호출 스레드에서 바로 실행하는 [ManualJobExecutor]로 바꾼다 (ADR-012).
 */
@Tag("integration")
@SpringBootTest(
    properties = [
        "app.auth.jwt-secret=integration-test-secret-integration-test-secret",
        "app.auth-throttle.proxy-secret=integration-proxy-secret-integration",
        "app.auth.admin-emails=admin@example.com",
        "app.demo.enabled=true",
        // 가입 횟수 제한(REQ-AUTH-06)은 AuthThrottleIntegrationTest가 따로 확인한다. 다른 테스트는 한 IP에서 여러 계정을 만든다
        "app.auth-throttle.signups-per-ip=1000",
        // 질문 조각 사이 간격 (Issue #16). 테스트는 기다리지 않는다
        "app.realtime.chunk-interval=0ms",
        // 주기 작업(heartbeat, 오래 멈춘 작업 복구)은 테스트가 직접 호출한다 (ADR-012)
        "app.async.scheduling-enabled=false",
        // 공고 주소 읽기 테스트는 테스트가 띄운 로컬 HTTP 서버를 읽는다 (ADR-017)
        "app.job-posting.fetch.allow-private-hosts=true",
        "app.job-posting.fetch.timeout=2s",
    ],
)
@AutoConfigureMockMvc
@Import(IntegrationTest.TestBeans::class)
abstract class IntegrationTest {

    @Autowired protected lateinit var mockMvc: MockMvc
    @Autowired protected lateinit var jdbc: JdbcTemplate
    @Autowired protected lateinit var clock: MutableClock
    @Autowired protected lateinit var jobExecutor: ManualJobExecutor
    @Autowired private lateinit var postingFetchLimiter: com.mockinterview.jobposting.application.PostingFetchLimiter

    @Autowired private lateinit var authThrottle: com.mockinterview.auth.application.AuthThrottle

    @BeforeEach
    fun resetState() {
        clock.setTo(DEFAULT_NOW)
        jobExecutor.reset()
        postingFetchLimiter.clear() // 공고 페이지 읽기 횟수는 서버 메모리에 남으므로 테스트마다 비운다
        authThrottle.clear() // 로그인 실패와 가입 횟수도 서버 메모리에 남는다
        val tables = jdbc.queryForList(
            """
            SELECT tablename FROM pg_tables
            WHERE schemaname = 'public' AND tablename <> 'flyway_schema_history'
            """.trimIndent(),
            String::class.java,
        )
        if (tables.isNotEmpty()) {
            jdbc.execute("TRUNCATE TABLE ${tables.joinToString { "\"$it\"" }} RESTART IDENTITY CASCADE")
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class TestBeans {
        @Bean
        @ServiceConnection
        fun postgres(): PostgreSQLContainer = POSTGRES

        /** 운영의 Clock 빈 대신 주입된다 (MutableClock도 Clock이므로 @Primary로 우선). */
        @Bean
        @Primary
        fun mutableClock(): MutableClock = MutableClock(DEFAULT_NOW)

        /** LLM 작업 실행기를 호출 스레드에서 바로 실행하는 구현으로 바꾼다 (ADR-012). `jobExecutor.hold()`로 PENDING을 관찰할 수 있다. */
        @Bean
        @Primary
        fun manualJobExecutor(): ManualJobExecutor = ManualJobExecutor()
    }

    companion object {
        val DEFAULT_NOW: java.time.Instant = java.time.Instant.parse("2026-12-05T00:00:00Z")

        // 운영(Heroku Postgres)과 같은 메이저 버전
        private val POSTGRES = PostgreSQLContainer("postgres:17-alpine").apply { withReuse(false) }
    }
}
