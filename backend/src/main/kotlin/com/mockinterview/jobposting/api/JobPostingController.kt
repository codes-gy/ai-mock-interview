package com.mockinterview.jobposting.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.jobposting.application.JobPostingAccepted
import com.mockinterview.jobposting.application.JobPostingDetail
import com.mockinterview.jobposting.application.JobPostingService
import com.mockinterview.jobposting.application.JobPostingSummary
import com.mockinterview.jobposting.application.RegisterJobPostingCommand
import com.mockinterview.jobposting.domain.JobPostingPolicy
import com.mockinterview.jobposting.domain.PostingUrlPolicy
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.net.URI

data class RegisterJobPostingRequest(
    @field:Schema(
        description = "공고 주소(http, https). 서버가 이 페이지를 읽어 본문을 얻는다 (ADR-017)",
        maxLength = PostingUrlPolicy.MAX_LENGTH,
        requiredMode = Schema.RequiredMode.REQUIRED,
    )
    val url: String? = null,
    @field:Schema(
        description = "공고 본문 (선택). 페이지를 읽지 못해 422 `JOB_POSTING_FETCH_FAILED`를 받았을 때만 붙여 넣어 보낸다. " +
            "보내면 페이지를 읽지 않는다. 앞뒤 공백을 뺀 길이가 ${JobPostingPolicy.MIN_TEXT_LENGTH}자 이상 ${JobPostingPolicy.MAX_TEXT_LENGTH}자 이하",
        minLength = JobPostingPolicy.MIN_TEXT_LENGTH,
        maxLength = JobPostingPolicy.MAX_TEXT_LENGTH,
    )
    val rawText: String? = null,
    @field:Schema(description = "지원 직무 (선택)", maxLength = JobPostingPolicy.MAX_JOB_ROLE_LENGTH)
    val jobRole: String? = null,
    @field:Schema(description = "연차 (선택)", minimum = "0", maximum = "50")
    val yearsOfExperience: Int? = null,
)

@RestController
@RequestMapping("/api/job-postings")
class JobPostingController(private val service: JobPostingService) {

    @Operation(
        summary = "공고 등록 (REQ-JD-01). 주소의 페이지를 읽어 본문을 얻고 202로 응답한다. 역량 추출은 비동기로 진행한다 (상태 변화는 /api/events). " +
            "페이지를 읽지 못하면 422 `JOB_POSTING_FETCH_FAILED`이고, 그때는 본문을 붙여 넣어 다시 보낸다 (ADR-017)",
    )
    @PostMapping
    fun register(
        @AuthenticationPrincipal user: CurrentUser,
        @Valid @RequestBody request: RegisterJobPostingRequest,
    ): ResponseEntity<JobPostingAccepted> {
        val accepted = service.register(user, RegisterJobPostingCommand(request.url, request.rawText, request.jobRole, request.yearsOfExperience))
        return ResponseEntity.accepted().location(URI.create("/api/job-postings/${accepted.id}")).body(accepted)
    }

    @Operation(summary = "내 공고 목록 (최신순)")
    @GetMapping
    fun list(@AuthenticationPrincipal user: CurrentUser): List<JobPostingSummary> = service.list(user)

    @Operation(summary = "공고 상세와 추출된 역량 (REQ-JD-02). 분석 상태도 여기서 확인한다")
    @GetMapping("/{id}")
    fun get(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): JobPostingDetail = service.get(user, id)

    @Operation(summary = "공고 삭제")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long) = service.delete(user, id)

    @Operation(summary = "분석에 실패한 공고를 다시 분석 (202). 대기 중이거나 완료된 공고는 409")
    @PostMapping("/{id}/analysis")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun restartAnalysis(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): JobPostingAccepted =
        service.restartAnalysis(user, id)
}
