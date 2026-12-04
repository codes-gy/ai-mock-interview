package com.mockinterview.evaluation.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.evaluation.application.EvaluationService
import com.mockinterview.evaluation.application.ReportAccepted
import com.mockinterview.evaluation.application.ReportView
import io.swagger.v3.oas.annotations.Operation
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/interviews/{id}/report")
class ReportController(private val service: EvaluationService) {

    @Operation(
        summary = "리포트 (REQ-EVAL-04). 평가 중(PENDING), 실패(EVAL_FAILED), 완료(EVALUATED) 상태와 결과",
        description = "남의 면접은 404, 아직 끝나지 않은 면접은 409. 상태 변화는 /api/events (resourceType INTERVIEW_REPORT, resourceId 면접 ID)",
    )
    @GetMapping
    fun report(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): ReportView = service.report(user, id)

    @Operation(summary = "재평가 (REQ-EVAL-05). 평가에 실패한 면접만, 최대 2회, 이용권 차감 없음. 그 외는 409")
    @PostMapping("/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun retry(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): ReportAccepted = service.retry(user, id)
}
