package com.mockinterview.interview.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.ownedBy
import com.mockinterview.interview.domain.InterviewEvent
import com.mockinterview.interview.domain.InterviewStateMachine
import com.mockinterview.interview.domain.InterviewStatus
import com.mockinterview.interview.infra.AnswerRepository
import com.mockinterview.interview.infra.InterviewRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

/** 평가 모듈이 보는 면접 요약 */
data class InterviewForEvaluation(
    val id: Long,
    val userId: Long,
    val jobPostingId: Long,
    val status: InterviewStatus,
    val questionCount: Int,
) {
    /** 면접이 끝났고 아직 평가 결과가 없는 상태(COMPLETED) */
    val isCompleted: Boolean get() = status == InterviewStatus.COMPLETED
}

/** 질문과 답변 한 쌍 (답변은 마스킹본, 건너뛰었으면 빈 문자열) */
data class Exchange(val answerId: Long?, val questionId: Long, val followUpIndex: Int, val question: String, val answer: String?, val skipped: Boolean, val timedOut: Boolean)

/** 본 질문 하나와 그 꼬리 질문들 */
data class MainQuestionTranscript(
    val seq: Int,
    val questionId: Long,
    val competencyId: Long?,
    val competencyName: String,
    /** 본 질문, 꼬리 질문 순서 */
    val exchanges: List<Exchange>,
) {
    val main: Exchange get() = exchanges.first()

    /** 본 질문을 건너뛰었으면 그 질문 전체를 건너뛴 것으로 본다(꼬리 질문도 만들지 않았다) */
    val skipped: Boolean get() = main.answer == null || main.skipped
}

/**
 * 평가 모듈(#10)을 위한 면접 모듈의 입구. 평가 모듈은 면접의 domain, infra에 직접 접근하지 않고 이 서비스만 쓴다.
 *
 * - 읽기: 소유권 확인, 채점할 질문과 답변(꼬리 질문 포함)
 * - 쓰기: 평가 결과에 따른 면접 상태 전이 (기획서 8장 COMPLETED에서 EVALUATED, EVAL_FAILED, 재평가 성공)
 */
@Service
class InterviewEvaluationPort(
    private val interviews: InterviewRepository,
    private val answers: AnswerRepository,
    private val lifecycle: InterviewLifecycle,
) {
    /** 내 면접 (없거나 남의 것이면 404) */
    @Transactional(readOnly = true)
    fun requireOwned(user: CurrentUser, interviewId: Long): InterviewForEvaluation =
        interviews.findById(interviewId).orElse(null).ownedBy(user) { it.userId }
            .let { InterviewForEvaluation(it.id, it.userId, it.jobPostingId, it.status, it.questionCount) }

    @Transactional(readOnly = true)
    fun find(interviewId: Long): InterviewForEvaluation? =
        interviews.findById(interviewId).orElse(null)
            ?.let { InterviewForEvaluation(it.id, it.userId, it.jobPostingId, it.status, it.questionCount) }

    /**
     * [before]보다 먼저 끝났는데 아직 COMPLETED인 면접 (Issue #53). 평가 모듈이 평가가 없는 것을 골라 복구한다.
     * 정상이면 완료 직후 평가가 시작되어 곧 EVALUATED나 EVAL_FAILED로 바뀌므로 대상은 많지 않다.
     */
    @Transactional(readOnly = true)
    fun completedEndedBefore(before: Instant): List<InterviewForEvaluation> =
        interviews.findByStatusAndEndedAtBefore(InterviewStatus.COMPLETED, before)
            .map { InterviewForEvaluation(it.id, it.userId, it.jobPostingId, it.status, it.questionCount) }

    /** 본 질문 순서대로, 각 본 질문에 꼬리 질문과 답변을 묶어 돌려준다 */
    @Transactional(readOnly = true)
    fun transcript(interviewId: Long): List<MainQuestionTranscript> {
        val interview = interviews.findById(interviewId).orElse(null) ?: return emptyList()
        val answerOf = answers.findByInterviewId(interviewId).associateBy { it.questionId }
        return interview.questions.groupBy { it.seq }.toSortedMap().map { (seq, questions) ->
            val ordered = questions.sortedBy { it.followUpIndex }
            val main = ordered.first()
            MainQuestionTranscript(
                seq = seq,
                questionId = main.id,
                competencyId = main.competencyId,
                competencyName = main.competencyName,
                exchanges = ordered.map { q ->
                    val a = answerOf[q.id]
                    Exchange(a?.id, q.id, q.followUpIndex, q.text, a?.textMasked, a?.skipped ?: false, a?.timedOut ?: false)
                },
            )
        }
    }

    /**
     * 평가 성공: COMPLETED면 EVALUATED, EVAL_FAILED면 재평가 성공으로 EVALUATED. 평가 모듈의 트랜잭션 안에서 부른다.
     * 면접이 이미 그 상태가 아니면(삭제 등) 아무것도 하지 않는다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun markEvaluated(interviewId: Long, now: Instant) {
        val interview = interviews.findByIdForUpdate(interviewId) ?: return
        val event = when (interview.status) {
            InterviewStatus.COMPLETED -> InterviewEvent.EVALUATION_SUCCEEDED
            InterviewStatus.EVAL_FAILED -> InterviewEvent.REEVALUATION_SUCCEEDED
            else -> return
        }
        interview.apply(event, now)
        lifecycle.publish(interview)
    }

    /** 평가 최종 실패: COMPLETED면 EVAL_FAILED. 재평가가 다시 실패하면 EVAL_FAILED 그대로다(표에 없는 전이를 만들지 않는다) */
    @Transactional(propagation = Propagation.MANDATORY)
    fun markEvaluationFailed(interviewId: Long, now: Instant) {
        val interview = interviews.findByIdForUpdate(interviewId) ?: return
        if (!InterviewStateMachine.canApply(interview.status, InterviewEvent.EVALUATION_FAILED)) return
        interview.apply(InterviewEvent.EVALUATION_FAILED, now)
        lifecycle.publish(interview)
    }
}
