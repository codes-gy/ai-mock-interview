package com.mockinterview.interview.domain

/** 면접 상태 (기획서 8장). `EVALUATED`, `EVAL_FAILED`는 평가 모듈(#10)이 쓴다. */
enum class InterviewStatus {
    READY,
    IN_PROGRESS,
    COMPLETED,
    ABANDONED,
    EXPIRED,
    FAILED,
    EVALUATED,
    EVAL_FAILED,
}

/** 상태를 바꾸는 사건 (기획서 8장 표의 "이벤트" 열) */
enum class InterviewEvent {
    /** 면접 시작 */
    START,

    /** 마지막 질문에 답변 */
    ANSWER_LAST_QUESTION,

    /** 사용자 포기 */
    ABANDON,

    /** 마지막 활동 후 24시간 */
    EXPIRE,

    /** 질문 생성 최종 실패 */
    QUESTION_GENERATION_FAILED,

    /** 평가 성공 */
    EVALUATION_SUCCEEDED,

    /** 평가 최종 실패 */
    EVALUATION_FAILED,

    /** 재평가 성공 (최대 2회는 평가 모듈이 센다) */
    REEVALUATION_SUCCEEDED,
}

/** 표에 없는 전이. 서비스가 409 `INVALID_STATE`로 바꾼다 (REQ-ITV-08). */
class InvalidTransitionException(val from: InterviewStatus, val event: InterviewEvent) :
    RuntimeException("$from 상태에서는 $event 할 수 없습니다")

/**
 * 면접 세션 상태 머신 (기획서 8장). 표에 있는 전이만 허용하고 나머지는 모두 거부한다.
 * 부수 효과(이용권 차감, 환불, 평가 시작)는 서비스가 전이 결과를 보고 한다.
 */
object InterviewStateMachine {
    private val transitions: Map<Pair<InterviewStatus, InterviewEvent>, InterviewStatus> = mapOf(
        (InterviewStatus.READY to InterviewEvent.START) to InterviewStatus.IN_PROGRESS,
        (InterviewStatus.IN_PROGRESS to InterviewEvent.ANSWER_LAST_QUESTION) to InterviewStatus.COMPLETED,
        (InterviewStatus.IN_PROGRESS to InterviewEvent.ABANDON) to InterviewStatus.ABANDONED,
        (InterviewStatus.IN_PROGRESS to InterviewEvent.EXPIRE) to InterviewStatus.EXPIRED,
        (InterviewStatus.IN_PROGRESS to InterviewEvent.QUESTION_GENERATION_FAILED) to InterviewStatus.FAILED,
        (InterviewStatus.COMPLETED to InterviewEvent.EVALUATION_SUCCEEDED) to InterviewStatus.EVALUATED,
        (InterviewStatus.COMPLETED to InterviewEvent.EVALUATION_FAILED) to InterviewStatus.EVAL_FAILED,
        (InterviewStatus.EVAL_FAILED to InterviewEvent.REEVALUATION_SUCCEEDED) to InterviewStatus.EVALUATED,
    )

    fun canApply(from: InterviewStatus, event: InterviewEvent): Boolean = (from to event) in transitions

    fun next(from: InterviewStatus, event: InterviewEvent): InterviewStatus =
        transitions[from to event] ?: throw InvalidTransitionException(from, event)
}
