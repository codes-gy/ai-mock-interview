package com.mockinterview.common.async

import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Duration
import java.util.concurrent.RejectedExecutionException

/**
 * 비동기 실행 정책 값 (ADR-012). `application.yml`의 `app.async.*` 한 곳에서 정한다.
 */
@ConfigurationProperties("app.async")
data class AsyncProperties(
    /** LLM 작업 실행 스레드 수. LLM 호출은 대부분 대기 시간이라 CPU 수보다 많아도 된다 */
    val workerThreads: Int = 4,
    /** 스레드가 모두 바쁠 때 쌓아 둘 작업 수. 넘치면 작업을 거부하고 기록한다 (그 작업은 오래 멈춘 작업 복구가 FAILED로 바꾼다) */
    val queueCapacity: Int = 100,
    /** 이 시간보다 오래 PENDING인 작업은 실행기가 사라진 것으로 보고 FAILED로 바꾼다 (기획 7장 LLM 정책과 함께) */
    val staleAfter: Duration = Duration.ofMinutes(5),
    /** 오래 멈춘 작업 검사 주기 */
    val staleCheckInterval: Duration = Duration.ofMinutes(1),
    /** SSE heartbeat 주기. Heroku는 55초 동안 아무것도 보내지 않으면 연결을 끊는다 */
    val sseHeartbeat: Duration = Duration.ofSeconds(15),
    /** SSE 연결 최대 유지 시간. 끝나면 브라우저 EventSource가 자동으로 다시 연결한다 */
    val sseTimeout: Duration = Duration.ofMinutes(30),
    /** 주기 작업(heartbeat, 복구)을 켠다. 통합 테스트는 끄고 직접 호출한다 */
    val schedulingEnabled: Boolean = true,
) {
    init {
        require(workerThreads > 0) { "app.async.worker-threads는 1 이상이어야 합니다" }
        require(sseHeartbeat < Duration.ofSeconds(55)) { "app.async.sse-heartbeat는 Heroku 55초 제한보다 짧아야 합니다" }
        require(!staleAfter.isNegative && !staleAfter.isZero) { "app.async.stale-after는 0보다 커야 합니다" }
    }
}

/**
 * LLM 작업을 실제로 돌리는 곳. 운영은 [ThreadPoolJobExecutor], 통합 테스트는 호출 스레드에서 바로 실행하는
 * `ManualJobExecutor`(test 소스)로 바뀐다. 모듈은 이 인터페이스 대신 [BackgroundJobs]를 쓴다.
 */
fun interface JobExecutor {
    fun execute(job: Runnable)
}

/** 운영 작업 실행기: 요청 스레드와 분리된 고정 크기 스레드 풀 */
class ThreadPoolJobExecutor(properties: AsyncProperties) : JobExecutor {
    private val pool = ThreadPoolTaskExecutor().apply {
        corePoolSize = properties.workerThreads
        maxPoolSize = properties.workerThreads
        queueCapacity = properties.queueCapacity
        setThreadNamePrefix(THREAD_PREFIX)
        // 큐가 넘쳐도 제출한 스레드에서 실행하지 않는다(CallerRunsPolicy 금지): 제출은 요청 트랜잭션의 afterCommit에서
        // 일어나는데, 거기서 작업을 돌리면 이미 커밋된 트랜잭션에 참여해 작업의 변경이 커밋되지 않는다.
        setRejectedExecutionHandler(java.util.concurrent.ThreadPoolExecutor.AbortPolicy())
        setWaitForTasksToCompleteOnShutdown(true)
        setAwaitTerminationSeconds(30)
        initialize()
    }

    override fun execute(job: Runnable) = pool.execute(job)

    fun shutdown() = pool.shutdown()

    companion object {
        const val THREAD_PREFIX = "llm-job-"
    }
}

/**
 * LLM 작업 제출 입구 (ADR-012, 아키텍처 설계서 3.3.1절).
 *
 * ```
 * // 1) 요청 트랜잭션 안에서 엔티티를 PENDING으로 저장한 뒤
 * backgroundJobs.submitAfterCommit("job-posting-analysis:$id") { analyzer.analyze(id, requestedAt, context) }
 * // 2) 202 Accepted 응답
 * ```
 *
 * - 트랜잭션 안에서 부르면 커밋된 뒤에 제출한다. 작업이 아직 커밋되지 않은 PENDING 행을 못 보는 경쟁을 막고,
 *   롤백되면 작업도 제출하지 않는다. 트랜잭션 밖이면 바로 제출한다.
 * - 작업이 던진 예외는 여기서 잡아 기록한다. 작업은 스스로 FAILED 처리를 해야 한다(못 하면 오래 멈춘 작업 복구가 처리).
 * - 실행기가 가득 차 거부하면 기록만 한다. 그 작업은 PENDING으로 남았다가 오래 멈춘 작업 복구가 FAILED로 바꾼다.
 * - 작업은 반드시 제출한 스레드가 아닌 곳에서 돌아야 한다. afterCommit 안의 스레드에는 끝난 트랜잭션이 아직 묶여 있어
 *   작업의 `TransactionTemplate`이 거기에 참여하면 변경이 커밋되지 않는다 (docs/05-dev-log.md).
 * - 작업 안에서는 보안 컨텍스트(로그인 사용자)가 없다. 필요한 값(userId, isDemo)은 미리 꺼내 람다에 담는다.
 */
class BackgroundJobs(private val executor: JobExecutor) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun submitAfterCommit(name: String, job: () -> Unit) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCommit() = submit(name, job)
            })
        } else {
            submit(name, job)
        }
    }

    private fun submit(name: String, job: () -> Unit) {
        try {
            executor.execute {
                try {
                    job()
                } catch (e: Exception) {
                    log.error("백그라운드 작업 실패 name={}", name, e)
                }
            }
        } catch (e: RejectedExecutionException) {
            log.error("작업 실행기가 가득 차 작업을 거부함 name={} (오래 멈춘 작업 복구가 FAILED로 바꾼다)", name, e)
        }
    }
}
