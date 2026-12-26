plugins {
    kotlin("jvm") version "2.4.21"
    kotlin("plugin.spring") version "2.4.21"
    kotlin("plugin.jpa") version "2.4.21"
    id("org.springframework.boot") version "4.2.0"
    id("info.solidsoft.pitest") version "1.19.0"
    jacoco
}

group = "com.mockinterview"
version = "0.1.0"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(17)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.jetbrains.kotlin:kotlin-reflect")
    implementation("tools.jackson.module:jackson-module-kotlin")
    implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
    implementation("com.anthropic:anthropic-java:3.17.0")
    implementation("com.nimbusds:nimbus-jose-jwt:10.9.1") // 액세스 토큰(JWT) 서명, 검증 (ADR-003)
    implementation("org.apache.pdfbox:pdfbox:3.0.8") // 이력서 PDF 텍스트 추출 (REQ-RES-01)
    implementation("org.jsoup:jsoup:1.21.2") // 공고 페이지 HTML에서 본문 뽑기 (REQ-JD-01, ADR-017)
    implementation("com.squareup.okhttp3:okhttp:4.12.0") // 공고 페이지 읽기: 검사한 IP로만 연결 (REQ-JD-01, ADR-017). anthropic-java와 같은 버전
    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation("io.kotest:kotest-assertions-core-jvm:6.2.7")
    testImplementation("io.kotest:kotest-property-jvm:6.2.7")
    testImplementation("io.mockk:mockk-jvm:1.14.13")
    testImplementation("com.tngtech.archunit:archunit-junit5:1.5.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

allOpen {
    annotation("jakarta.persistence.Entity")
    annotation("jakarta.persistence.MappedSuperclass")
    annotation("jakarta.persistence.Embeddable")
}

// 단위, 아키텍처 테스트: Docker 없이 빠르게 실행된다.
tasks.test {
    useJUnitPlatform { excludeTags("integration") }
    finalizedBy(tasks.jacocoTestReport)
}

// 통합 테스트: Testcontainers(PostgreSQL)가 필요하다. @Tag("integration")
val integrationTest by tasks.registering(Test::class) {
    description = "Testcontainers 기반 통합 테스트"
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("integration") }
    shouldRunAfter(tasks.test)
    // SmokeIntegrationTest가 쓰는 API 문서를 산출물로 선언한다.
    // 선언하지 않으면 빌드 캐시에서 복원될 때 파일이 빠져 계약 검사가 실패한다. (#26)
    outputs.file(layout.buildDirectory.file("openapi/openapi.json"))
}

tasks.withType<Test>().configureEach {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

// 커버리지: 단위 + 통합 테스트 결과를 합산한다.
tasks.jacocoTestReport {
    executionData.setFrom(fileTree(layout.buildDirectory).include("jacoco/*.exec"))
    reports {
        xml.required = true
        html.required = true
    }
    classDirectories.setFrom(
        files(classDirectories.files.map {
            fileTree(it) {
                exclude("**/config/**", "**/*Application*", "**/dto/**", "**/api/*Request*", "**/api/*Response*")
            }
        })
    )
}
integrationTest { finalizedBy(tasks.jacocoTestReport) }

tasks.named<org.springframework.boot.gradle.tasks.bundling.BootJar>("bootJar") {
    archiveFileName = "app.jar"
}
tasks.named<Jar>("jar") { enabled = false }

// 변이 테스트 (PIT, docs/03-testing.md 3장, 11장). 순수 로직인 domain 패키지만 대상으로 하고 단위 테스트만 돌린다.
// 시간이 오래 걸려 CI 필수 검사에는 넣지 않는다(수동 워크플로 mutation.yml). 실행: ./gradlew pitest
// 결과: build/reports/pitest/index.html, mutations.xml
pitest {
    pitestVersion = "1.30.2"
    junit5PluginVersion = "1.2.3"
    targetClasses = setOf("com.mockinterview.*.domain.*")
    targetTests = setOf("com.mockinterview.*")
    excludedGroups = setOf("integration")
    threads = 4
    outputFormats = setOf("HTML", "XML")
    timestampedReports = false
    mutators = setOf("DEFAULTS")
}

tasks.named("pitest") {
    // 결과가 실행 환경(경로)에 따라 달라질 수 있어 빌드 캐시에서 복원하지 않는다
    outputs.cacheIf { false }
    doFirst {
        // Windows에서 프로젝트 경로에 ASCII가 아닌 글자(예: 한글 폴더 이름)가 있으면 PIT 하위 JVM이 테스트 클래스를
        // 찾지 못해 모든 변이가 NO_COVERAGE로 나온다. 잘못된 점수를 남기지 않도록 바로 멈춘다.
        val path = rootDir.absolutePath
        if (System.getProperty("os.name").startsWith("Windows") && path.any { it.code > 127 }) {
            throw GradleException(
                "PIT는 Windows에서 ASCII가 아닌 경로($path)에서 동작하지 않습니다. " +
                    "영문 경로에 작업 폴더를 만들어 실행하세요. 예: git worktree add C:/work/pit HEAD (docs/03-testing.md 8장)",
            )
        }
    }
}
