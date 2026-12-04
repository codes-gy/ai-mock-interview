package com.mockinterview.interview.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.common.events.UserEvent
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.credit.application.CreditService
import com.mockinterview.credit.domain.RefundReason
import com.mockinterview.interview.domain.Interview
import com.mockinterview.interview.domain.InterviewEvent
import com.mockinterview.interview.domain.InterviewRules
import com.mockinterview.interview.domain.InterviewStatus
import com.mockinterview.interview.domain.InvalidTransitionException
import com.mockinterview.interview.domain.NextStep
import com.mockinterview.interview.infra.AnswerRepository
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component
import java.time.Instant

/** SSE 이벤트의 resourceType (프론트 `features/interviews`가 같은 값을 쓴다) */
const val INTERVIEW_RESOURCE = "INTERVIEW"

/**
 * 면접이 `COMPLETED`가 되면 같은 트랜잭션에서 발행한다 (REQ-ITV-07 "평가 시작").
 *
 * 평가 모듈(#10)이 시작하는 자리: `@TransactionalEventListener(phase = AFTER_COMMIT)`로 받아
 * 평가를 PENDING으로 저장하고 작업 실행기에 채점을 제출한다. 이 모듈은 평가를 알지 못한다.
 */
data class InterviewCompleted(val interviewId: Long, val userId: Long, val completedAt: Instant)

/**
 * 상태 전이와 그 부수 효과(환불, 이벤트)를 한곳에서 한다 (기획서 8장 "부수 효과" 열).
 * 모든 메서드는 호출한 쪽의 트랜잭션 안에서, 면접 행을 잠근 뒤에 부른다.
 */
@Component
class InterviewLifecycle(
    private val answers: AnswerRepository,
    private val credits: CreditService,
    private val events: UserEventHub,
    private val applicationEvents: ApplicationEventPublisher,
    private val rules: InterviewRules,
    private val questions: QuestionStreamer,
) {
    fun publish(interview: Interview) {
        events.publish(interview.userId, UserEvent.statusChanged(INTERVIEW_RESOURCE, interview.id, interview.status.name))
        questions.announce(interview) // 새 지금 질문이 있으면 커밋 뒤에 조각으로 보낸다 (REQ-RT-01)
    }

    /** 질문 생성 최종 실패: `FAILED`와 이용권 환불을 같은 트랜잭션에서 (REQ-LLM-04, REQ-CRD-04). 환불은 멱등이다 */
    fun failQuestionGeneration(interview: Interview, requestedAt: Instant?, now: Instant): Boolean {
        if (!interview.failQuestionGeneration(requestedAt, now)) return false
        credits.refundForInterview(interview.userId, interview.id, RefundReason.SYSTEM_FAILURE)
        publish(interview)
        return true
    }

    /** 사용자 포기 (REQ-ITV-07). 답변 0개면 환불. 진행 중이 아니면 409 */
    fun abandon(interview: Interview, now: Instant) {
        transition { interview.apply(InterviewEvent.ABANDON, now) }
        refundIfNoAnswer(interview, RefundReason.ABANDONED_WITHOUT_ANSWER)
        publish(interview)
    }

    /** 마지막 활동 후 24시간이 지났으면 `EXPIRED`로 바꾼다 (REQ-ITV-06). 답변 0개면 환불. 바꿨으면 true */
    fun expireIfDue(interview: Interview, now: Instant): Boolean {
        if (interview.status != InterviewStatus.IN_PROGRESS || !rules.isExpired(interview.lastActivityAt, now)) return false
        interview.apply(InterviewEvent.EXPIRE, now)
        refundIfNoAnswer(interview, RefundReason.EXPIRED_WITHOUT_ANSWER)
        publish(interview)
        return true
    }

    /** 다음 단계로 간 결과를 알린다. 마지막 질문까지 끝났으면 평가 모듈이 받을 이벤트도 낸다 */
    fun advanced(interview: Interview, step: NextStep, now: Instant) {
        if (step == NextStep.COMPLETE) applicationEvents.publishEvent(InterviewCompleted(interview.id, interview.userId, now))
        publish(interview)
    }

    private fun refundIfNoAnswer(interview: Interview, reason: RefundReason) {
        if (rules.refundsOnUserEnd(answers.countByInterviewId(interview.id).toInt())) {
            credits.refundForInterview(interview.userId, interview.id, reason)
        }
    }

    companion object {
        /** 상태 머신이 거부한 전이를 409 `INVALID_STATE`로 바꾼다 (REQ-ITV-08) */
        inline fun <T> transition(block: () -> T): T =
            try {
                block()
            } catch (e: InvalidTransitionException) {
                throw BusinessException(ErrorCode.INVALID_STATE, "${e.from} 상태의 면접에서는 할 수 없는 요청입니다")
            }
    }
}
