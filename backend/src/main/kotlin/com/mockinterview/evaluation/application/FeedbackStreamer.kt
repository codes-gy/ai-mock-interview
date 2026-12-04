package com.mockinterview.evaluation.application

import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.events.ChunkedTextSender
import com.mockinterview.common.events.NamedEvent
import com.mockinterview.common.events.StreamSnapshotSource
import com.mockinterview.evaluation.domain.EvaluationStatus
import com.mockinterview.evaluation.infra.EvaluationRepository
import org.springframework.stereotype.Component

/** 질문별 피드백 조각 (SSE `feedback-chunk`). [seq]는 본 질문 번호 */
data class FeedbackChunk(val seq: Int, val index: Int, val total: Int, val text: String)

/** 질문별 피드백 완성본 (SSE `feedback-snapshot`). 평가가 끝난 면접에 연결하거나 다시 연결하면 먼저 받는다 */
data class FeedbackSnapshot(val seq: Int, val text: String)

/**
 * 평가 피드백의 실시간 표시 (REQ-RT-01–03, Issue #16 방식 B, ADR-013).
 * 채점 결과가 검사와 마스킹을 거쳐 저장되고 커밋된 뒤에만 질문별 피드백을 본 질문 번호 순서로 조각내 보낸다.
 * 채점이 실패하면 저장하지 않으므로 보낼 것도 없다 (REQ-RT-03). 재평가에 성공하면 그때 보낸다.
 */
@Component
class FeedbackStreamer(
    private val sender: ChunkedTextSender,
    private val jobs: BackgroundJobs,
    private val evaluations: EvaluationRepository,
) : StreamSnapshotSource {

    /** 평가를 저장한 트랜잭션 안에서 부른다. 커밋 뒤 작업 실행기에서 보낸다 */
    fun announce(interviewId: Long, feedback: List<Pair<Int, String>>) {
        if (!sender.hasListeners(interviewId)) return // 보는 화면이 없으면 작업을 만들지 않는다
        jobs.submitAfterCommit("feedback-stream:$interviewId") {
            for ((seq, text) in feedback.sortedBy { it.first }) {
                if (!sender.send(interviewId, CHUNK_EVENT, text) { i, total, chunk -> FeedbackChunk(seq, i, total, chunk) }) return@submitAfterCommit
            }
        }
    }

    /** 평가가 끝났으면 질문별 피드백 완성본. 소유권은 연결을 받는 면접 모듈이 먼저 확인한다 */
    override fun snapshots(interviewId: Long): List<NamedEvent> {
        val evaluation = evaluations.findByInterviewId(interviewId) ?: return emptyList()
        if (evaluation.status != EvaluationStatus.EVALUATED) return emptyList()
        return evaluation.questions.sortedBy { it.seq }.map { NamedEvent(SNAPSHOT_EVENT, FeedbackSnapshot(it.seq, it.feedback)) }
    }

    companion object {
        const val CHUNK_EVENT = "feedback-chunk"
        const val SNAPSHOT_EVENT = "feedback-snapshot"
    }
}
