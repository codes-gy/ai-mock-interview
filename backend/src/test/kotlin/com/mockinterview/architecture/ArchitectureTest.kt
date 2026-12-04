package com.mockinterview.architecture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZonedDateTime

/**
 * 아키텍처 설계서 3.2절의 의존 규칙. 에이전트가 구조를 무너뜨리면 여기서 실패한다.
 */
class ArchitectureTest {

    private val classes: JavaClasses = ClassFileImporter()
        .withImportOption(ImportOption.DoNotIncludeTests())
        .importPackages("com.mockinterview")

    @Test
    fun `TECH domain 패키지는 Spring 프레임워크에 의존하지 않는다`() {
        noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAPackage("org.springframework..")
            .allowEmptyShould(true)
            .check(classes)
    }

    @Test
    fun `TECH domain 패키지는 api, application, infra 계층에 의존하지 않는다`() {
        noClasses().that().resideInAPackage("..domain..")
            .should().dependOnClassesThat().resideInAnyPackage("..api..", "..application..", "..infra..")
            .allowEmptyShould(true)
            .check(classes)
    }

    @Test
    fun `TECH 실제 LLM 클라이언트는 llm 패키지 밖에서 참조할 수 없다 (ADR-004)`() {
        noClasses().that().resideOutsideOfPackage("com.mockinterview.llm..")
            .should().dependOnClassesThat().resideInAPackage("com.mockinterview.llm.infra..")
            .check(classes)
    }

    @Test
    fun `TECH llm 패키지 밖에서는 LlmClient를 직접 쓰지 않고 LlmGateway를 거친다 (ADR-004)`() {
        noClasses().that().resideOutsideOfPackage("com.mockinterview.llm..")
            .should().dependOnClassesThat().haveFullyQualifiedName("com.mockinterview.llm.application.LlmClient")
            .orShould().dependOnClassesThat().haveFullyQualifiedName("com.mockinterview.llm.application.LlmClientSelector")
            .check(classes)
    }

    @Test
    fun `TECH 현재 시각은 주입된 Clock으로만 얻는다 (ADR-007)`() {
        noClasses()
            .should().callMethod(Instant::class.java, "now")
            .orShould().callMethod(LocalDateTime::class.java, "now")
            .orShould().callMethod(LocalDate::class.java, "now")
            .orShould().callMethod(ZonedDateTime::class.java, "now")
            .orShould().callMethod(OffsetDateTime::class.java, "now")
            .orShould().callMethod(System::class.java, "currentTimeMillis")
            .because("시간 경계 테스트를 위해 Clock 빈을 주입받아야 한다")
            .check(classes)
    }

    /**
     * OpenAPI 문서(springdoc)는 스키마를 클래스의 짧은 이름으로 구별한다. 두 모듈에 같은 이름의 응답 클래스가 있으면
     * 한쪽 스키마가 다른 쪽을 덮어써 프론트 타입이 조용히 틀어진다(#19에서 privacy와 admin의 PurgeRunView가 겹침).
     */
    @Test
    fun `TECH API 문서에 들어가는 클래스(api, application의 최상위 클래스와 모든 enum)는 짧은 이름이 겹치지 않는다`() {
        val exposed = classes.filter { c ->
            !c.isNestedClass && !c.isAnonymousClass && !c.simpleName.endsWith("Kt") &&
                (c.packageName.contains(".api") || c.packageName.contains(".application") || c.isEnum)
        }
        val duplicates = exposed.groupBy { it.simpleName }.filterValues { it.size > 1 }
            .mapValues { (_, list) -> list.map { it.name } }
        org.junit.jupiter.api.Assertions.assertTrue(duplicates.isEmpty(), "짧은 이름이 겹치는 클래스: $duplicates")
    }
}
