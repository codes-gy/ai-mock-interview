package com.mockinterview.growth.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.growth.application.GrowthService
import com.mockinterview.growth.application.GrowthView
import io.swagger.v3.oas.annotations.Operation
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class GrowthController(private val service: GrowthService) {

    @Operation(summary = "성장 추적 (REQ-GRW-01, 02). 평가가 끝난 면접의 회차별 총점, 역량별 점수 추이, 약한 역량")
    @GetMapping("/api/growth")
    fun growth(@AuthenticationPrincipal user: CurrentUser): GrowthView = service.growth(user)
}
