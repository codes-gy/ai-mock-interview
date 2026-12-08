package com.mockinterview.resume.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** REQ-RES-01 이력서 텍스트 정책. PDF에서 추출한 텍스트에 적용한다 */
class ResumePolicyTest {

    @Test
    fun `REQ-RES-01 경계 추출 텍스트는 20,000자까지 받고 20,001자부터 거부한다`() {
        ResumePolicy.textViolation("가".repeat(20_000)).shouldBeNull()
        ResumePolicy.textViolation("가".repeat(20_001)) shouldBe ResumePolicy.LENGTH_MESSAGE
    }

    @Test
    fun `REQ-RES-01 경계 글자 수는 앞뒤 공백을 빼고 코드 포인트로 센다`() {
        ResumePolicy.textViolation("  ${"가".repeat(20_000)}\n ").shouldBeNull()
        ResumePolicy.textViolation("𠀀".repeat(20_000)).shouldBeNull() // UTF-16으로는 40,000
        ResumePolicy.textViolation(" \n\t ") shouldBe ResumePolicy.BLANK_MESSAGE
    }
}
