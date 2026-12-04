package com.mockinterview.privacy.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.privacy.application.PurgeRunView
import com.mockinterview.privacy.application.PurgeService
import com.mockinterview.privacy.application.PurgeTrigger
import com.mockinterview.privacy.application.UserDataService
import io.swagger.v3.oas.annotations.Operation
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/me/data")
class UserDataController(private val service: UserDataService) {

    @Operation(
        summary = "내 데이터 삭제 (REQ-RET-03). 이력서, 공고, 면접 기록을 모두 지운다. 계정과 이용권은 남는다",
        description = "진행 중인 면접이 있으면 409 INVALID_STATE (먼저 끝내거나 포기)",
    )
    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deleteAll(@AuthenticationPrincipal user: CurrentUser) = service.deleteAll(user)
}

/** 운영자 전용 (`/api/admin` 아래 경로는 ADMIN만, REQ-AUTH-04) */
@RestController
@RequestMapping("/api/admin/purge-runs")
class AdminPurgeController(private val purge: PurgeService) {

    @Operation(summary = "이력서 원본 파기 작업을 지금 실행 (REQ-RET-04). 결과(대상 건수, 삭제 건수)를 돌려주고 기록한다")
    @PostMapping
    fun run(): PurgeRunView = purge.purgeExpiredOriginals(PurgeTrigger.MANUAL)

    @Operation(summary = "최근 파기 작업 실행 기록 20건 (최신순)")
    @GetMapping
    fun recent(): List<PurgeRunView> = purge.recentRuns()
}
