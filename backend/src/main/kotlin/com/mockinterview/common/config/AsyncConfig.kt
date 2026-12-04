package com.mockinterview.common.config

import com.mockinterview.common.async.AsyncProperties
import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.async.JobExecutor
import com.mockinterview.common.async.StaleJobHandler
import com.mockinterview.common.async.StaleJobRecovery
import com.mockinterview.common.async.ThreadPoolJobExecutor
import com.mockinterview.common.events.UserEventHub
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.annotation.Primary
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/** 비동기 LLM 작업 기반 조립 (ADR-012, 아키텍처 설계서 3.3.1절). */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(AsyncProperties::class)
class AsyncConfig {

    @Bean(destroyMethod = "shutdown")
    fun threadPoolJobExecutor(properties: AsyncProperties) = ThreadPoolJobExecutor(properties)

    @Bean
    fun backgroundJobs(executor: JobExecutor) = BackgroundJobs(executor)

    /** 사용자별 상태 변화 스트림(`/api/events`). 같은 타입의 빈이 둘이라 기본으로 주입되는 쪽이다 */
    @Bean(destroyMethod = "closeAll")
    @Primary
    fun userEventHub(jsonMapper: JsonMapper, properties: AsyncProperties) = UserEventHub(jsonMapper, properties.sseTimeout)

    /** 면접별 질문 텍스트 스트림(`/api/interviews/{id}/stream`, Issue #16). 키는 면접 ID다 */
    @Bean("interviewStreamHub", destroyMethod = "closeAll")
    fun interviewStreamHub(jsonMapper: JsonMapper, properties: AsyncProperties) = UserEventHub(jsonMapper, properties.sseTimeout)

    @Bean
    fun staleJobRecovery(handlers: List<StaleJobHandler>, properties: AsyncProperties, clock: Clock) =
        StaleJobRecovery(handlers, properties, clock)
}

/**
 * 주기 작업. `app.async.scheduling-enabled=false`(통합 테스트)면 만들지 않는다. 테스트는 같은 메서드를 직접 부른다.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty("app.async.scheduling-enabled", havingValue = "true", matchIfMissing = true)
class AsyncSchedules(
    private val hubs: List<UserEventHub>,
    private val recovery: StaleJobRecovery,
) {
    /** 모든 SSE 스트림(상태 변화, 면접 질문)에 보낸다. Heroku는 55초 동안 아무것도 오지 않으면 연결을 끊는다 */
    @Scheduled(fixedDelayString = "\${app.async.sse-heartbeat:15s}")
    fun heartbeat() {
        hubs.forEach { it.sendHeartbeats() }
    }

    @Scheduled(fixedDelayString = "\${app.async.stale-check-interval:1m}", initialDelayString = "\${app.async.stale-check-interval:1m}")
    fun recoverStaleJobs() {
        recovery.recoverStaleJobs()
    }

    /** dyno가 재시작되면 이전 프로세스의 작업은 사라졌다. 시작하자마자 한 번 정리한다. */
    @EventListener(ApplicationReadyEvent::class)
    fun recoverOnStartup() {
        recovery.recoverStaleJobs()
    }
}
