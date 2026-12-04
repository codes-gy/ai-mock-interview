package com.mockinterview.common.async

import com.mockinterview.support.ManualJobExecutor
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionSynchronizationUtils
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class BackgroundJobsTest {

    private val executor = ManualJobExecutor()
    private val jobs = BackgroundJobs(executor)

    @AfterEach
    fun clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization()
    }

    @Test
    fun `TECH 트랜잭션 밖에서 제출한 작업은 바로 실행기로 넘어간다`() {
        val ran = mutableListOf<String>()
        jobs.submitAfterCommit("job") { ran += "job" }
        ran shouldBe listOf("job")
    }

    @Test
    fun `TECH 트랜잭션 안에서 제출한 작업은 커밋된 뒤에만 실행된다`() {
        val ran = mutableListOf<String>()
        TransactionSynchronizationManager.initSynchronization()

        jobs.submitAfterCommit("job") { ran += "job" }
        ran.shouldBeEmpty() // 아직 커밋 전: 작업이 PENDING 행을 못 보는 경쟁을 막는다

        TransactionSynchronizationUtils.invokeAfterCommit(TransactionSynchronizationManager.getSynchronizations())
        ran shouldBe listOf("job")
    }

    @Test
    fun `TECH 트랜잭션이 롤백되면 작업을 실행하지 않는다`() {
        val ran = mutableListOf<String>()
        TransactionSynchronizationManager.initSynchronization()
        jobs.submitAfterCommit("job") { ran += "job" }

        TransactionSynchronizationManager.clearSynchronization() // 커밋 콜백 없이 끝남 = 롤백
        ran.shouldBeEmpty()
    }

    @Test
    fun `TECH 작업이 예외를 던져도 제출한 쪽으로 전파되지 않는다`() {
        val ran = mutableListOf<String>()
        jobs.submitAfterCommit("boom") { error("실패") } // 예외 없이 돌아와야 한다 (BackgroundJobs가 잡아서 기록)
        jobs.submitAfterCommit("next") { ran += "next" }
        ran shouldBe listOf("next")
    }

    @Test
    fun `TECH 실행기가 가득 차 거부해도 제출한 쪽으로 예외가 전파되지 않는다`() {
        val full = BackgroundJobs { throw java.util.concurrent.RejectedExecutionException("가득 참") }
        full.submitAfterCommit("rejected") { error("실행되면 안 됨") }
    }

    @Test
    fun `TECH 수동 실행기도 제출한 스레드가 아닌 스레드에서 작업을 실행한다`() {
        val thread = AtomicReference<Thread>()
        jobs.submitAfterCommit("isolated") { thread.set(Thread.currentThread()) }
        thread.get() shouldNotBe Thread.currentThread()
    }

    @Test
    fun `TECH 대기 모드의 수동 실행기는 runQueued를 부를 때까지 작업을 미룬다`() {
        val ran = mutableListOf<Int>()
        executor.hold()
        jobs.submitAfterCommit("a") { ran += 1 }
        jobs.submitAfterCommit("b") { ran += 2 }
        ran.shouldBeEmpty()
        executor.queued shouldBe 2

        executor.runQueued() shouldBe 2
        ran shouldBe listOf(1, 2)
    }

    @Test
    fun `TECH 스레드 풀 실행기는 호출 스레드가 아닌 별도 스레드에서 작업을 실행한다`() {
        val pool = ThreadPoolJobExecutor(AsyncProperties())
        try {
            val latch = CountDownLatch(1)
            val thread = AtomicReference<Thread>()
            BackgroundJobs(pool).submitAfterCommit("async") {
                thread.set(Thread.currentThread())
                latch.countDown()
            }
            latch.await(5, TimeUnit.SECONDS) shouldBe true
            thread.get() shouldNotBe Thread.currentThread()
            thread.get().name.startsWith(ThreadPoolJobExecutor.THREAD_PREFIX) shouldBe true
        } finally {
            pool.shutdown()
        }
    }
}
