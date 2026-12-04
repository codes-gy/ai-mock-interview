package com.mockinterview.share.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.share.application.CreatedShareLink
import com.mockinterview.share.application.PublicReportView
import com.mockinterview.share.application.ShareLinkService
import com.mockinterview.share.application.ShareLinkView
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Schema
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

data class CreateShareLinkRequest(
    @field:Schema(description = "공유 기간 (1, 7, 30일 중 하나, 기본 7일)", allowableValues = ["1", "7", "30"])
    val expiresInDays: Int? = null,
)

@RestController
class ShareLinkController(private val service: ShareLinkService) {

    @Operation(
        summary = "리포트 공유 링크 만들기 (REQ-SHR-01). 토큰은 이 응답에서만 볼 수 있다",
        description = "평가가 끝난 내 면접만. 기간은 1, 7, 30일(기본 7일), 그 외 400. 남의 면접 404, 평가 전 409",
    )
    @PostMapping("/api/interviews/{id}/share-links")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @AuthenticationPrincipal user: CurrentUser,
        @PathVariable id: Long,
        @RequestBody(required = false) request: CreateShareLinkRequest?,
    ): CreatedShareLink = service.create(user, id, request?.expiresInDays)

    @Operation(summary = "이 면접의 공유 링크 목록 (상태, 만료 시각, 열람 횟수, 마지막 열람 시각, REQ-SHR-04)")
    @GetMapping("/api/interviews/{id}/share-links")
    fun list(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long): List<ShareLinkView> = service.list(user, id)

    @Operation(summary = "공유 링크 취소 (REQ-SHR-03). 취소한 뒤 그 링크는 410")
    @DeleteMapping("/api/share-links/{linkId}")
    fun revoke(@AuthenticationPrincipal user: CurrentUser, @PathVariable linkId: Long): ShareLinkView = service.revoke(user, linkId)

    @Operation(
        summary = "공유 리포트 열람 (비로그인, REQ-SHR-02). 마스킹된 리포트만",
        description = "없는 토큰 404, 만료(만료 시각 정각부터)나 취소 410",
    )
    @GetMapping("/api/public/reports/{token}")
    fun open(@PathVariable token: String): PublicReportView = service.open(token)
}
