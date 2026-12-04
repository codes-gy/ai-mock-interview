package com.mockinterview.interview.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** 답변 뒤에 할 일 (기획서 8장: 질문 단위로 ASKING, ANSWERED, (FOLLOW_UP_ASKING, FOLLOW_UP_ANSWERED) 최대 2회, NEXT) */
enum class NextStep {
    /** 같은 질문의 꼬리 질문을 만든다 */
    FOLLOW_UP,

    /** 다음 본 질문으로 간다 */
    NEXT_QUESTION,

    /** 마지막 질문까지 끝났다 (`COMPLETED`) */
    COMPLETE,
}

/** 하루 시작 상한을 세는 구간 [start, endExclusive) */
data class DayWindow(val start: Instant, val endExclusive: Instant)

/**
 * 면접 진행 규칙 (기획서 6.3절, 6.5절 REQ-LLM-06, 6.8절 REQ-CRD-04). 값은 `app.interview.*`(InterviewProperties)에서 온다.
 *
 * 시간 경계는 모두 "정책 값 정각까지는 허용, 넘으면 위반"이다 (제한 시간 180초 정각 제출은 정상, 만료 24시간 정각은 유지).
 */
data class InterviewRules(
    /** 꼬리 질문: 질문당 최대 횟수 */
    val maxFollowUps: Int,
    /** 답변 제한 시간 (서버 시각 기준) */
    val answerTimeLimit: Duration,
    /** 답변 최대 길이 (글자 수) */
    val maxAnswerLength: Int,
    /** 마지막 활동 후 이 시간이 지나면 만료 */
    val expireAfter: Duration,
    /** 사용자당 하루 면접 시작 상한 */
    val dailyStartLimit: Int,
    /** 하루 시작 상한의 날짜를 나누는 시간대 (서비스 대상이 한국 사용자라 한국 시간 자정 기준) */
    val dayZone: ZoneId,
) {
    init {
        require(maxFollowUps >= 0) { "꼬리 질문 상한은 0 이상이어야 합니다" }
        require(maxAnswerLength > 0) { "답변 최대 길이는 1 이상이어야 합니다" }
        require(dailyStartLimit > 0) { "하루 시작 상한은 1 이상이어야 합니다" }
    }

    val answerLengthMessage: String get() = "답변은 ${maxAnswerLength}자 이하여야 합니다"

    /**
     * 답변 뒤에 할 일. [answeredFollowUpIndex]는 방금 답한 질문의 꼬리 질문 차수다(본 질문 0, 첫 꼬리 질문 1, ...).
     * 건너뛴 답변에는 꼬리 질문을 만들지 않는다(파고들 내용이 없음).
     */
    fun nextStep(answeredFollowUpIndex: Int, skipped: Boolean, isLastMainQuestion: Boolean): NextStep = when {
        !skipped && answeredFollowUpIndex <= maxFollowUps -> NextStep.FOLLOW_UP
        isLastMainQuestion -> NextStep.COMPLETE
        else -> NextStep.NEXT_QUESTION
    }

    /** 빈 답변(공백만 포함)은 건너뛰기로 저장한다 (REQ-ITV-02) */
    fun isSkip(text: String): Boolean = text.isBlank()

    /** 길이를 넘으면 사용자에게 보여 줄 이유, 아니면 null. 이모지 같은 보조 평면 문자도 한 글자로 센다. */
    fun answerViolation(text: String): String? =
        if (text.codePointCount(0, text.length) > maxAnswerLength) answerLengthMessage else null

    /** 제한 시간 정각까지는 정상, 그 뒤는 시간 초과 (REQ-ITV-04) */
    fun isTimedOut(askedAt: Instant, submittedAt: Instant): Boolean = submittedAt.isAfter(deadline(askedAt))

    fun deadline(askedAt: Instant): Instant = askedAt.plus(answerTimeLimit)

    fun remaining(askedAt: Instant, now: Instant): Duration {
        val left = Duration.between(now, deadline(askedAt))
        return if (left.isNegative) Duration.ZERO else left
    }

    /** 마지막 활동 후 [expireAfter] 정각까지는 유지, 넘으면 만료 (REQ-ITV-06) */
    fun isExpired(lastActivityAt: Instant, now: Instant): Boolean = now.isAfter(expiresAt(lastActivityAt))

    fun expiresAt(lastActivityAt: Instant): Instant = lastActivityAt.plus(expireAfter)

    /** 포기, 만료는 답변(건너뛰기 포함) 0개일 때만 환불한다 (REQ-CRD-04) */
    fun refundsOnUserEnd(answerCount: Int): Boolean = answerCount == 0

    /** 오늘 이미 시작한 횟수가 상한에 닿았으면 true (REQ-LLM-06) */
    fun dailyLimitReached(startedToday: Int): Boolean = startedToday >= dailyStartLimit

    fun dayWindow(now: Instant): DayWindow {
        val day: LocalDate = now.atZone(dayZone).toLocalDate()
        return DayWindow(day.atStartOfDay(dayZone).toInstant(), day.plusDays(1).atStartOfDay(dayZone).toInstant())
    }
}
