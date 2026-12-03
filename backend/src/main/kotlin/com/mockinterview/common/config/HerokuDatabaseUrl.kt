package com.mockinterview.common.config

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

/**
 * Heroku의 `DATABASE_URL`(postgres://user:password@host:port/db)을 Spring의 JDBC 설정으로 변환한다.
 * 컨테이너 배포에서는 Heroku Java 빌드팩이 JDBC URL을 만들어 주지 않기 때문이다. (ADR-010)
 */
object HerokuDatabaseUrl {

    data class JdbcSettings(val url: String, val username: String, val password: String)

    private val SUPPORTED_SCHEMES = setOf("postgres", "postgresql")
    private const val DEFAULT_PORT = 5432

    fun parse(databaseUrl: String): JdbcSettings {
        val uri = try {
            URI(databaseUrl.trim())
        } catch (e: Exception) {
            throw IllegalArgumentException("DATABASE_URL 형식이 올바르지 않습니다", e)
        }
        require(uri.scheme in SUPPORTED_SCHEMES) { "지원하지 않는 DATABASE_URL 스킴: ${uri.scheme}" }
        val host = requireNotNull(uri.host?.takeIf { it.isNotBlank() }) { "DATABASE_URL에 호스트가 없습니다" }
        val database = uri.path?.removePrefix("/")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("DATABASE_URL에 데이터베이스 이름이 없습니다")
        val userInfo = uri.rawUserInfo?.split(":", limit = 2)
            ?: throw IllegalArgumentException("DATABASE_URL에 계정 정보가 없습니다")
        require(userInfo.size == 2) { "DATABASE_URL에 비밀번호가 없습니다" }
        val port = if (uri.port == -1) DEFAULT_PORT else uri.port

        return JdbcSettings(
            url = "jdbc:postgresql://$host:$port/$database?sslmode=require",
            username = decode(userInfo[0]),
            password = decode(userInfo[1]),
        )
    }

    /** `DATABASE_URL`이 있고 `SPRING_DATASOURCE_URL`이 없을 때만 적용한다. */
    fun applyTo(env: Map<String, String>, setProperty: (String, String) -> Unit) {
        val databaseUrl = env["DATABASE_URL"]?.takeIf { it.isNotBlank() } ?: return
        if (!env["SPRING_DATASOURCE_URL"].isNullOrBlank()) return
        val settings = parse(databaseUrl)
        setProperty("spring.datasource.url", settings.url)
        setProperty("spring.datasource.username", settings.username)
        setProperty("spring.datasource.password", settings.password)
    }

    private fun decode(value: String) = URLDecoder.decode(value, StandardCharsets.UTF_8)
}
