package com.mockinterview.support

import com.mockinterview.common.async.JobExecutor

/**
 * 테스트용 작업 실행기 (ADR-012, 아키텍처 설계서 3.3.1절). 통합 테스트에서는 운영의 스레드 풀 대신 이 구현이 쓰인다.
 *
 * - 기본(즉시 모드): 새 스레드에서 실행하고 끝날 때까지 기다린다. 그래서 요청이 끝나면 작업도 끝나 있다(결정적).
 * - [hold] 후: 작업을 쌓아 두기만 한다. `PENDING` 상태를 관찰한 뒤 [runQueued]로 실행한다.
 *
 * 제출한 스레드에서 직접 돌리지 않는 이유: 제출은 요청 트랜잭션의 afterCommit에서 일어나는데, 그 스레드에는 끝난
 * 트랜잭션이 아직 묶여 있어 작업의 트랜잭션이 거기에 참여하고 커밋되지 않는다. 운영(스레드 풀)과 같은 조건을 만든다.
 */
class ManualJobExecutor : JobExecutor {
    private val pending = ArrayDeque<Runnable>()
    @Volatile private var holding = false

    val queued: Int @Synchronized get() = pending.size

    @Synchronized
    fun hold() {
        holding = true
    }

    /** 즉시 모드로 되돌리고 쌓인 작업을 버린다. */
    @Synchronized
    fun reset() {
        holding = false
        pending.clear()
    }

    /** 쌓인 작업을 제출 순서대로 하나씩 실행하고(끝날 때까지 기다림) 실행한 개수를 돌려준다. 즉시 모드로 돌아가지는 않는다. */
    fun runQueued(): Int {
        var count = 0
        while (true) {
            val job = synchronized(this) { pending.removeFirstOrNull() } ?: return count
            runIsolated(job)
            count++
        }
    }

    /** 쌓인 작업 중 가장 먼저 제출된 하나만 실행한다(그 작업이 새로 제출한 작업은 쌓인 채로 둔다). 실행했으면 true */
    fun runNext(): Boolean {
        val job = synchronized(this) { pending.removeFirstOrNull() } ?: return false
        runIsolated(job)
        return true
    }

    override fun execute(job: Runnable) {
        val run = synchronized(this) {
            if (holding) {
                pending.addLast(job)
                false
            } else true
        }
        if (run) runIsolated(job)
    }

    private fun runIsolated(job: Runnable) {
        var failure: Throwable? = null
        val thread = Thread({ job.run() }, "manual-job")
        thread.setUncaughtExceptionHandler { _, e -> failure = e }
        thread.start()
        thread.join(JOIN_TIMEOUT_MS)
        check(!thread.isAlive) { "작업이 ${JOIN_TIMEOUT_MS}ms 안에 끝나지 않았습니다" }
        failure?.let { throw it }
    }

    private companion object {
        const val JOIN_TIMEOUT_MS = 30_000L
    }
}
