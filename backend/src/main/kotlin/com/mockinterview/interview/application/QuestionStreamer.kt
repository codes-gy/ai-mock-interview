package com.mockinterview.interview.application

import com.mockinterview.common.async.BackgroundJobs
import com.mockinterview.common.events.ChunkedTextSender
import com.mockinterview.interview.domain.Interview
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap

/** 질문 조각 (SSE `question-chunk`). [index]는 0부터, [total]은 이 질문의 조각 수 */
data class QuestionChunk(val questionId: Long, val index: Int, val total: Int, val text: String)

/** 지금 질문의 완성본 (SSE `question-snapshot`). 연결하거나 다시 연결하면 먼저 받는다 */
data class QuestionSnapshot(val questionId: Long, val text: String)

/**
 * 질문과 꼬리 질문의 실시간 표시 (REQ-RT-01–03, Issue #16 방식 B, ADR-013).
 *
 * LLM 출력은 게이트웨이가 완성본으로 받아 모든 검사(스키마, 인젝션 출력 검사, 재요청)를 통과한 뒤에만 저장된다.
 * 이 클래스는 저장이 커밋된 뒤 그 텍스트를 조각으로 나눠 면접 스트림(`/api/interviews/{id}/stream`)으로 보낸다.
 * - 실패한 생성은 저장되지 않으므로 미완성 텍스트는 보내지도 저장하지도 않는다 (REQ-RT-03)
 * - 연결하거나 다시 연결하면 지금 질문의 완성본을 먼저 보낸다. 화면은 질문 ID로 바꿔 끼워 중복 없이 보인다 (REQ-RT-02)
 * - 실제 생성 대기 시간은 줄지 않는다(완성 뒤 점진 표시)
 */
@Component
class QuestionStreamer(
    private val sender: ChunkedTextSender,
    private val jobs: BackgroundJobs,
) {
    /** 면접마다 마지막으로 보낸 질문. 같은 질문을 두 번 흘려보내지 않는다 */
    private val lastStreamed = ConcurrentHashMap<Long, Long>()

    /**
     * 면접의 지금 질문이 새로 정해졌으면 커밋 뒤에 조각으로 보낸다. 면접 상태를 바꾼 트랜잭션 안에서 부른다.
     * 새 질문의 ID는 커밋할 때 정해지므로 질문 엔티티를 잡아 두었다가 커밋 뒤에 읽는다.
     */
    fun announce(interview: Interview) {
        val question = interview.currentQuestion ?: return
        val interviewId = interview.id
        // 보는 화면이 없으면 작업을 만들지 않는다. 화면은 상태 변화 이벤트와 조회 API로 전체 텍스트를 받는다
        if (!sender.hasListeners(interviewId)) return
        jobs.submitAfterCommit("question-stream:$interviewId") {
            val id = question.id
            if (lastStreamed.put(interviewId, id) == id) return@submitAfterCommit
            sender.send(interviewId, CHUNK_EVENT, question.text) { i, total, chunk -> QuestionChunk(id, i, total, chunk) }
        }
    }

    companion object {
        const val CHUNK_EVENT = "question-chunk"
        const val SNAPSHOT_EVENT = "question-snapshot"
    }
}
