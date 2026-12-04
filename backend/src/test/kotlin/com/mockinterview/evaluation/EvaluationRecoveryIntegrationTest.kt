package com.mockinterview.evaluation

import com.mockinterview.common.async.StaleJobRecovery
import com.mockinterview.evaluation.EvaluationSupport.finishWithLastSkipped
import com.mockinterview.evaluation.EvaluationSupport.reportJson
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.support.AuthSupport.login
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 완료 이벤트 처리가 실패해 평가 없이 남은 면접 복구 (Issue #53, REQ-ITV-07 "평가 시작", ADR-012 5단계).
 * 이벤트 처리 실패(또는 그 사이 서버 재시작)는 완료 직후 평가 행을 지워서 만든다.
 */
class EvaluationRecoveryIntegrationTest : IntegrationTest() {

    @Autowired lateinit var recovery: StaleJobRecovery
    @Autowired lateinit var fake: FakeLlmClient

    @AfterEach
    fun cleanUp() = fake.reset()

    private fun evaluationCount(id: Long) = jdbc.queryForObject("SELECT COUNT(*) FROM evaluations WHERE interview_id = ?", Int::class.java, id)!!

    private fun relogin() = mockMvc.login("user@example.com").session()

    /** 면접을 끝내고, 완료 이벤트 처리가 남긴 평가를 없애 "평가 없는 COMPLETED"를 만든다. 쌓인 채점 작업도 버린다 */
    private fun completedWithoutEvaluation(): Long {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishWithLastSkipped(session, id) { jobExecutor.hold() }
        jdbc.update("DELETE FROM evaluations WHERE interview_id = ?", id)
        jobExecutor.reset()
        jdbc.queryForObject("SELECT status FROM interviews WHERE id = ?", String::class.java, id) shouldBe "COMPLETED"
        evaluationCount(id) shouldBe 0
        fake.reset()
        return id
    }

    @Test
    fun `REQ-ITV-07 TECH 평가가 없는 COMPLETED 면접은 완료 후 5분이 지나면 복구가 평가를 만들어 채점한다`() {
        val id = completedWithoutEvaluation()

        clock.advance(Duration.ofMinutes(5).plusMillis(1))
        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 1

        evaluationCount(id) shouldBe 1
        mockMvc.reportJson(relogin(), id)["status"].stringValue() shouldBe "EVALUATED"
        jdbc.queryForObject("SELECT status FROM interviews WHERE id = ?", String::class.java, id) shouldBe "EVALUATED"
    }

    @Test
    fun `REQ-ITV-07 TECH 완료 직후부터 정확히 5분까지는 정상 처리 중으로 보고 건드리지 않는다`() {
        val id = completedWithoutEvaluation()

        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 0
        clock.advance(Duration.ofMinutes(4).plusSeconds(59))
        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 0
        clock.advance(Duration.ofSeconds(1)) // 정확히 5분
        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 0
        evaluationCount(id) shouldBe 0

        clock.advance(Duration.ofMillis(1))
        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 1
    }

    @Test
    fun `REQ-ITV-07 TECH 복구를 두 번 실행해도 평가는 하나이고 채점도 한 번이다`() {
        val id = completedWithoutEvaluation()
        clock.advance(Duration.ofMinutes(6))

        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 1
        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 0

        evaluationCount(id) shouldBe 1
        fake.receivedRequests().count { it.task == LlmTaskType.ANSWER_SCORING } shouldBe 1
    }

    @Test
    fun `REQ-ITV-07 TECH 복구가 동시에 두 번 돌아도 평가는 하나만 생긴다`() {
        repeat(3) {
            jdbc.update("DELETE FROM users WHERE email = 'user@example.com'")
            val id = completedWithoutEvaluation()
            clock.advance(Duration.ofMinutes(6))

            val created = concurrently({ recovery.recoverStaleJobs()["evaluation-missing"] ?: -1 }, { recovery.recoverStaleJobs()["evaluation-missing"] ?: -1 })

            created.sum() shouldBe 1
            evaluationCount(id) shouldBe 1
            fake.receivedRequests().count { it.task == LlmTaskType.ANSWER_SCORING } shouldBe 1
        }
    }

    @Test
    fun `REQ-EVAL-04 평가가 아직 없는 COMPLETED 면접의 리포트는 평가 준비 중(PREPARING)이다`() {
        val id = completedWithoutEvaluation()

        val report = mockMvc.reportJson(relogin(), id)

        report["status"].stringValue() shouldBe "PREPARING"
        report["totalScore"].isNull shouldBe true
    }

    @Test
    fun `REQ-ITV-07 TECH 평가가 이미 있는 면접(PENDING 포함)은 복구 대상이 아니다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishWithLastSkipped(session, id) { jobExecutor.hold() } // 평가 PENDING인 채로 멈춤
        clock.advance(Duration.ofMinutes(6))

        recovery.recoverStaleJobs()["evaluation-missing"] shouldBe 0
        evaluationCount(id) shouldBe 1
    }

    private fun <T> concurrently(vararg tasks: () -> T): List<T> {
        val barrier = CyclicBarrier(tasks.size)
        val pool = Executors.newFixedThreadPool(tasks.size)
        try {
            return tasks.map { task -> pool.submit(Callable { barrier.await(10, TimeUnit.SECONDS); task() }) }
                .map { it.get(60, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }
}
