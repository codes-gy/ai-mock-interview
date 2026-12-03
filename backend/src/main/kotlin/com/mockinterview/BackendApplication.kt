package com.mockinterview

import com.mockinterview.common.config.HerokuDatabaseUrl
import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class BackendApplication

fun main(args: Array<String>) {
    // Heroku는 DATABASE_URL(postgres://...)만 제공하므로 시작 전에 JDBC 설정으로 바꾼다. (ADR-010)
    HerokuDatabaseUrl.applyTo(System.getenv()) { key, value -> System.setProperty(key, value) }
    runApplication<BackendApplication>(*args)
}
