package com.mockinterview.admin.api

import com.mockinterview.admin.application.AdminMetricsService
import com.mockinterview.admin.application.AdminMetricsView
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate

@RestController
class AdminMetricsController(private val service: AdminMetricsService) {

    @Operation(
        summary = "운영 지표 (REQ-ADM-01~03). 운영자만, 그 외 403 (REQ-ADM-04)",
        description = "날짜는 한국 시간 기준이고 시작과 끝을 포함한다. 생략하면 오늘까지 7일, 최대 92일. 개인 식별 정보는 넣지 않는다",
    )
    @GetMapping("/api/admin/metrics")
    fun metrics(
        @Parameter(description = "시작 날짜 (yyyy-MM-dd)") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @Parameter(description = "끝 날짜 (yyyy-MM-dd)") @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
    ): AdminMetricsView = service.metrics(from, to)
}
