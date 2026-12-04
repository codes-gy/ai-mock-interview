package com.mockinterview.common.api

import org.springframework.beans.factory.annotation.Value
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

data class SystemInfoResponse(
    /** 애플리케이션 버전 */
    val version: String,
    /** LLM 동작 방식: fake(가짜 LLM, 데모, 테스트) 또는 real */
    val llmProvider: String,
)

@RestController
@RequestMapping("/api/system")
class SystemController(
    @param:Value("\${app.version}") private val version: String,
    @param:Value("\${app.llm.provider}") private val llmProvider: String,
) {
    @GetMapping("/info")
    fun info() = SystemInfoResponse(version = version, llmProvider = llmProvider)
}
