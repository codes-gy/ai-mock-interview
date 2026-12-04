package com.mockinterview.interview.domain

import com.mockinterview.interview.domain.InterviewEvent.ABANDON
import com.mockinterview.interview.domain.InterviewEvent.ANSWER_LAST_QUESTION
import com.mockinterview.interview.domain.InterviewEvent.EVALUATION_FAILED
import com.mockinterview.interview.domain.InterviewEvent.EVALUATION_SUCCEEDED
import com.mockinterview.interview.domain.InterviewEvent.EXPIRE
import com.mockinterview.interview.domain.InterviewEvent.QUESTION_GENERATION_FAILED
import com.mockinterview.interview.domain.InterviewEvent.REEVALUATION_SUCCEEDED
import com.mockinterview.interview.domain.InterviewEvent.START
import com.mockinterview.interview.domain.InterviewStatus.ABANDONED
import com.mockinterview.interview.domain.InterviewStatus.COMPLETED
import com.mockinterview.interview.domain.InterviewStatus.EVALUATED
import com.mockinterview.interview.domain.InterviewStatus.EVAL_FAILED
import com.mockinterview.interview.domain.InterviewStatus.EXPIRED
import com.mockinterview.interview.domain.InterviewStatus.FAILED
import com.mockinterview.interview.domain.InterviewStatus.IN_PROGRESS
import com.mockinterview.interview.domain.InterviewStatus.READY
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/**
 * 기획서 8장 상태 머신 표. 표에 있는 전이 8개만 허용하고, 나머지 (상태 x 이벤트) 조합은 모두 거부한다 (REQ-ITV-08).
 * 표를 테스트 안에 그대로 옮겨 적었다. 구현의 표를 읽어 기대값을 만들면 구현이 틀려도 테스트가 통과한다.
 */
class InterviewStateMachineTest {

    @ParameterizedTest(name = "{0} + {1} = {2}")
    @MethodSource("allowed")
    fun `REQ-ITV-08 기획서 8장 표에 있는 전이는 허용된다`(from: InterviewStatus, event: InterviewEvent, to: InterviewStatus) {
        InterviewStateMachine.next(from, event) shouldBe to
        InterviewStateMachine.canApply(from, event) shouldBe true
    }

    @ParameterizedTest(name = "{0} + {1} 거부")
    @MethodSource("disallowed")
    fun `REQ-ITV-08 표에 없는 전이는 모두 거부된다`(from: InterviewStatus, event: InterviewEvent) {
        val e = shouldThrow<InvalidTransitionException> { InterviewStateMachine.next(from, event) }
        e.from shouldBe from
        e.event shouldBe event
        InterviewStateMachine.canApply(from, event) shouldBe false
    }

    @Test
    fun `REQ-ITV-08 허용 전이와 거부 전이를 합치면 모든 상태와 이벤트 조합이다`() {
        (allowed().count() + disallowed().count()) shouldBe InterviewStatus.entries.size * InterviewEvent.entries.size
        allowed().count() shouldBe 8
    }

    companion object {
        private val TABLE = listOf(
            Triple(READY, START, IN_PROGRESS),
            Triple(IN_PROGRESS, ANSWER_LAST_QUESTION, COMPLETED),
            Triple(IN_PROGRESS, ABANDON, ABANDONED),
            Triple(IN_PROGRESS, EXPIRE, EXPIRED),
            Triple(IN_PROGRESS, QUESTION_GENERATION_FAILED, FAILED),
            Triple(COMPLETED, EVALUATION_SUCCEEDED, EVALUATED),
            Triple(COMPLETED, EVALUATION_FAILED, EVAL_FAILED),
            Triple(EVAL_FAILED, REEVALUATION_SUCCEEDED, EVALUATED),
        )

        @JvmStatic
        fun allowed() = TABLE.map { (from, event, to) -> Arguments.of(from, event, to) }.stream()

        @JvmStatic
        fun disallowed() = InterviewStatus.entries.flatMap { from ->
            InterviewEvent.entries
                .filter { event -> TABLE.none { it.first == from && it.second == event } }
                .map { Arguments.of(from, it) }
        }.stream()
    }
}
