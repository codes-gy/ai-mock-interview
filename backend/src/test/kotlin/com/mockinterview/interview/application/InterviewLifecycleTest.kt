package com.mockinterview.interview.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.interview.domain.InterviewEvent
import com.mockinterview.interview.domain.InterviewStateMachine
import com.mockinterview.interview.domain.InterviewStatus
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

/** 상태 머신이 거부한 전이는 API에서 409 INVALID_STATE가 된다 (REQ-ITV-08) */
class InterviewLifecycleTest {

    @ParameterizedTest(name = "{0} + {1}")
    @MethodSource("disallowed")
    fun `REQ-ITV-08 표에 없는 전이는 모두 409 INVALID_STATE로 바뀐다`(from: InterviewStatus, event: InterviewEvent) {
        val e = shouldThrow<BusinessException> { InterviewLifecycle.transition { InterviewStateMachine.next(from, event) } }
        e.code shouldBe ErrorCode.INVALID_STATE
        e.code.status.value() shouldBe 409
    }

    companion object {
        @JvmStatic
        fun disallowed() = InterviewStatus.entries.flatMap { from ->
            InterviewEvent.entries.filterNot { InterviewStateMachine.canApply(from, it) }.map { Arguments.of(from, it) }
        }.stream()
    }
}
