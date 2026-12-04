package com.mockinterview.interview.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.interview.application.AnswerAccepted
import com.mockinterview.interview.application.InterviewAccepted
import com.mockinterview.interview.application.InterviewService
import com.mockinterview.interview.application.InterviewSummary
import com.mockinterview.interview.application.InterviewView
import com.mockinterview.interview.application.StartInterviewCommand
import com.mockinterview.interview.application.SubmitAnswerCommand
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType

data class StartInterviewRequest(
    @field:Schema(description = "면접에 쓸 공고 (역량 분석이 끝난 내 공고)")
    val jobPostingId: Long,
    @field:Schema(description = "본 질문 수 (선택, 기본 5)", minimum = "3", maximum = "10")
    val questionCount: Int? = null,
    @field:Schema(description = "면접에 쓸 이력서 (선택, 경험 추출이 끝난 내 이력서). 있으면 질문의 40% 이상(올림)이 이력서 경험 기반이고 부족 역량 질문이 1개 이상이다")
    val resumeId: Long? = null,
)

data class SubmitAnswerRequest(
    @field:Schema(description = "답하는 질문 (현재 질문)")
    val questionId: Long,
    @field:Schema(description = "답변. 비어 있으면 건너뛰기로 저장한다", maxLength = 3000)
    val text: String,
)

@RestController
@RequestMapping("/api/interviews")
class InterviewController(private val service: InterviewService) {

    @Operation(
        summary = "면접 시작 (REQ-ITV-01). 이용권 1개를 차감하고 202로 응답한다. 질문은 비동기로 만든다 (상태 변화는 /api/events)",
        description = "이용권 부족 402, 진행 중 면접이 있으면 409, 하루 시작 상한(10회)을 넘으면 429",
    )
    @PostMapping
    fun start(@AuthenticationPrincipal user: CurrentUser, @RequestBody request: StartInterviewRequest): ResponseEntity<InterviewAccepted> {
        val accepted = service.start(user, StartInterviewCommand(request.jobPostingId, request.questionCount, request.resumeId))
        return ResponseEntity.accepted().location(URI.create("/api/interviews/${accepted.id}")).body(accepted)
    }

    @Operation(summary = "내 면접 목록 (최신순)")
    @GetMapping
    fun list(@AuthenticationPrincipal user: CurrentUser): List<InterviewSummary> = service.list(user)

    @Operation(summary = "면접 상태와 현재 질문, 남은 시간 (REQ-ITV-06 이어하기)")
    @GetMapping("/{id}")
    fun get(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): InterviewView = service.get(user, id)

    @Operation(
        summary = "답변 제출 (REQ-ITV-02~05). 202로 응답하고 꼬리 질문은 비동기로 만든다",
        description = "같은 Idempotency-Key로 다시 보내면 처음 결과를 돌려준다. 이미 답한 질문에 다른 키로 보내면 409 DUPLICATE, 진행 중이 아니면 409 INVALID_STATE",
    )
    @PostMapping("/{id}/answers")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun submitAnswer(
        @AuthenticationPrincipal user: CurrentUser,
        @PathVariable id: Long,
        @Parameter(description = "재전송을 구별하는 키 (1–100자). 같은 답변을 다시 보낼 때는 같은 값을 쓴다", required = true)
        @RequestHeader(name = "Idempotency-Key", required = false) idempotencyKey: String?,
        @RequestBody request: SubmitAnswerRequest,
    ): AnswerAccepted = service.submitAnswer(user, id, idempotencyKey, SubmitAnswerCommand(request.questionId, request.text))

    @Operation(summary = "면접 기록 삭제 (REQ-RET-03). 질문, 답변, 평가, 리포트도 함께 지운다. 진행 중이면 409(먼저 포기), 남의 면접은 404")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long) = service.delete(user, id)

    @Operation(
        summary = "질문 실시간 표시 스트림 (SSE, REQ-RT-01–03). 연결하면 지금 질문의 완성본(question-snapshot), 새 질문이 정해지면 조각(question-chunk)",
        description = "검사를 통과해 저장된 질문만 보낸다. 15초마다 heartbeat 주석. 남의 면접은 404",
    )
    @GetMapping("/{id}/stream", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun stream(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long, response: HttpServletResponse): SseEmitter {
        // 프록시(Next.js rewrites, Vercel)가 압축하거나 버퍼링하지 않도록 한다
        response.setHeader("Cache-Control", "no-cache, no-transform")
        response.setHeader("X-Accel-Buffering", "no")
        return service.openStream(user, id)
    }

    @Operation(summary = "면접 포기 (REQ-ITV-07). 답변 0개면 이용권을 돌려준다. 진행 중이 아니면 409")
    @PostMapping("/{id}/abandon")
    fun abandon(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): InterviewView = service.abandon(user, id)
}
