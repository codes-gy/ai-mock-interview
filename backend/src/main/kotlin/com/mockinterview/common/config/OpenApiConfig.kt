package com.mockinterview.common.config

import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.servers.Server
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/** 생성되는 OpenAPI 문서가 실행 환경(포트 등)에 따라 달라지지 않도록 고정한다. (ADR-009) */
@Configuration(proxyBeanMethods = false)
class OpenApiConfig {
    @Bean
    fun openApi(): OpenAPI = OpenAPI()
        .info(Info().title("AI 모의면접 API").version("v1"))
        .servers(listOf(Server().url("/")))
}
