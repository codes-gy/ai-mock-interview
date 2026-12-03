package com.mockinterview.common.config

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class HerokuDatabaseUrlTest {

    @Test
    fun `TECH Heroku DATABASE_URL을 SSL이 켜진 JDBC 설정으로 바꾼다`() {
        val settings = HerokuDatabaseUrl.parse("postgres://user1:secretpw@ec2-1-2-3-4.compute.amazonaws.com:5432/d8abc")

        settings.url shouldBe "jdbc:postgresql://ec2-1-2-3-4.compute.amazonaws.com:5432/d8abc?sslmode=require"
        settings.username shouldBe "user1"
        settings.password shouldBe "secretpw"
    }

    @Test
    fun `TECH postgresql 스킴도 지원한다`() {
        HerokuDatabaseUrl.parse("postgresql://u:p@host:6543/db").url shouldBe
            "jdbc:postgresql://host:6543/db?sslmode=require"
    }

    @Test
    fun `TECH 포트가 없으면 5432를 쓴다`() {
        HerokuDatabaseUrl.parse("postgres://u:p@host/db").url shouldBe "jdbc:postgresql://host:5432/db?sslmode=require"
    }

    @Test
    fun `TECH URL 인코딩된 비밀번호를 복원한다`() {
        HerokuDatabaseUrl.parse("postgres://u:p%40ss%3Aword@host:5432/db").password shouldBe "p@ss:word"
    }

    @Test
    fun `TECH 비밀번호 안의 콜론은 첫 번째 콜론만 구분자로 쓴다`() {
        HerokuDatabaseUrl.parse("postgres://u:a:b@host:5432/db").password shouldBe "a:b"
    }

    @Test
    fun `TECH 지원하지 않는 스킴은 거부한다`() {
        shouldThrow<IllegalArgumentException> { HerokuDatabaseUrl.parse("mysql://u:p@host:3306/db") }
    }

    @Test
    fun `TECH 데이터베이스 이름, 계정, 비밀번호가 없으면 거부한다`() {
        shouldThrow<IllegalArgumentException> { HerokuDatabaseUrl.parse("postgres://u:p@host:5432/") }
        shouldThrow<IllegalArgumentException> { HerokuDatabaseUrl.parse("postgres://host:5432/db") }
        shouldThrow<IllegalArgumentException> { HerokuDatabaseUrl.parse("postgres://u@host:5432/db") }
    }

    @Test
    fun `TECH DATABASE_URL이 있으면 Spring 데이터소스 속성을 설정한다`() {
        val props = mutableMapOf<String, String>()
        HerokuDatabaseUrl.applyTo(mapOf("DATABASE_URL" to "postgres://u:p@host:5432/db")) { k, v -> props[k] = v }

        props shouldBe mapOf(
            "spring.datasource.url" to "jdbc:postgresql://host:5432/db?sslmode=require",
            "spring.datasource.username" to "u",
            "spring.datasource.password" to "p",
        )
    }

    @Test
    fun `TECH SPRING_DATASOURCE_URL이 따로 있으면 DATABASE_URL을 무시한다`() {
        val props = mutableMapOf<String, String>()
        HerokuDatabaseUrl.applyTo(
            mapOf("DATABASE_URL" to "postgres://u:p@host:5432/db", "SPRING_DATASOURCE_URL" to "jdbc:postgresql://x/y"),
        ) { k, v -> props[k] = v }

        props.shouldBeEmpty()
    }

    @Test
    fun `TECH DATABASE_URL이 없거나 비어 있으면 아무것도 하지 않는다`() {
        val props = mutableMapOf<String, String>()
        HerokuDatabaseUrl.applyTo(emptyMap()) { k, v -> props[k] = v }
        HerokuDatabaseUrl.applyTo(mapOf("DATABASE_URL" to "  ")) { k, v -> props[k] = v }

        props.shouldBeEmpty()
    }
}
