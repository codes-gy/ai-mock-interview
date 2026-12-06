package com.mockinterview.resume.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.resume.application.GapAnalysisView
import com.mockinterview.resume.application.ResumeAccepted
import com.mockinterview.resume.application.ResumeDetail
import com.mockinterview.resume.application.ResumeService
import com.mockinterview.resume.application.ResumeSummary
import com.mockinterview.resume.application.ResumeUpload
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.http.ContentDisposition
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.ModelAttribute
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.multipart.MultipartFile
import java.net.URI

/** 업로드 양식 (multipart/form-data). PDF 파일과 텍스트 중 하나만 보낸다 */
data class ResumeUploadForm(
    @field:Schema(description = "이력서 PDF (5MB 이하)", type = "string", format = "binary")
    val file: MultipartFile? = null,
    /** 예전 글 붙여 넣기 입력. 이제는 받지 않으며 보내면 400이다 (ADR-016). API 문서에는 보이지 않는다 */
    @field:Schema(hidden = true)
    val text: String? = null,
    @field:Schema(description = "제목 (선택). 없으면 파일 이름이나 본문 첫 줄")
    val title: String? = null,
)

data class GapAnalysisRequest(val jobPostingId: Long)

@RestController
@RequestMapping("/api/resumes")
class ResumeController(private val service: ResumeService) {

    @Operation(
        summary = "이력서 업로드 (REQ-RES-01). PDF만 받는다. 202로 바로 응답하고 경험 추출은 비동기로 진행한다 (상태 변화는 /api/events)",
        description = "PDF가 없거나 PDF가 아닌 파일, 5MB 초과, 추출 텍스트 20,000자 초과, 텍스트를 추출할 수 없는 PDF(이미지 스캔본)면 400",
    )
    @PostMapping(consumes = [MediaType.MULTIPART_FORM_DATA_VALUE])
    fun upload(@AuthenticationPrincipal user: CurrentUser, @ModelAttribute form: ResumeUploadForm): ResponseEntity<ResumeAccepted> {
        val file = form.file?.takeUnless { it.isEmpty && it.originalFilename.isNullOrBlank() }
        val accepted = service.upload(user, ResumeUpload(file?.originalFilename, file?.bytes, form.text, form.title))
        return ResponseEntity.accepted().location(URI.create("/api/resumes/${accepted.id}")).body(accepted)
    }

    @Operation(summary = "내 이력서 목록 (최신순)")
    @GetMapping
    fun list(@AuthenticationPrincipal user: CurrentUser): List<ResumeSummary> = service.list(user)

    @Operation(summary = "이력서 상세: 마스킹된 본문, 추출한 경험, 인젝션 경고 (REQ-RES-01, 02)")
    @GetMapping("/{id}")
    fun get(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): ResumeDetail = service.get(user, id)

    @Operation(
        summary = "내가 올린 PDF 원본 (REQ-RES-05). 브라우저 안에서 보도록 inline으로 보내고 저장하지 않게 한다",
        description = "남의 이력서나 원본 파일이 없는 이력서(예전에 글로 올린 것)는 404, 보관 기간(30일)이 지나 지웠으면 410",
    )
    // produces를 정하지 않는다: 404, 410 오류는 Problem Details(JSON)로 내보내야 해서 응답 형식을 PDF로 묶지 않는다
    @GetMapping("/{id}/original")
    fun original(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): ResponseEntity<ByteArray> {
        val original = service.original(user, id)
        return ResponseEntity.ok()
            .contentType(MediaType.APPLICATION_PDF)
            .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(original.fileName, Charsets.UTF_8).build().toString())
            // 개인정보가 담긴 원본이라 브라우저와 중간 서버가 저장하지 않게 한다
            .header(HttpHeaders.CACHE_CONTROL, "no-store, private")
            .body(original.bytes)
    }

    @Operation(summary = "이력서 삭제")
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long) = service.delete(user, id)

    @Operation(summary = "경험 추출에 실패한 이력서를 다시 분석 (202). 대기 중이거나 완료된 이력서는 409")
    @PostMapping("/{id}/analysis")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun restartAnalysis(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): ResumeAccepted =
        service.restartAnalysis(user, id)

    @Operation(
        summary = "공고와 비교해 부족 역량 분석 요청 (REQ-RES-03, 202). 이미 분석 중이거나 끝났으면 그 결과를 돌려준다",
        description = "남의 공고나 이력서는 404, 역량 분석이나 경험 추출이 끝나지 않았으면 409",
    )
    @PostMapping("/{id}/gap-analyses")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun requestGapAnalysis(
        @AuthenticationPrincipal user: CurrentUser,
        @PathVariable id: Long,
        @RequestBody request: GapAnalysisRequest,
    ): GapAnalysisView = service.requestGapAnalysis(user, id, request.jobPostingId)

    @Operation(summary = "부족 역량 분석 결과 (REQ-RES-03). 공고 역량마다 근거 유무와 부족 역량 목록. 요청한 적 없으면 404")
    @GetMapping("/{id}/gap-analyses/{jobPostingId}")
    fun gapAnalysis(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long, @PathVariable jobPostingId: Long): GapAnalysisView =
        service.gapAnalysis(user, id, jobPostingId)
}
