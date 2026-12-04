package com.mockinterview.resume.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class ResumePolicyTest {

    @Test
    fun `REQ-RES-01 경계 PDF는 5MB까지 허용하고 5MB를 1바이트라도 넘으면 거부한다`() {
        ResumePolicy.fileSizeViolation(5L * 1024 * 1024).shouldBeNull()
        ResumePolicy.fileSizeViolation(5L * 1024 * 1024 + 1).shouldNotBeNull() shouldContain "5MB"
        ResumePolicy.fileSizeViolation(0).shouldNotBeNull()
    }

    @Test
    fun `REQ-RES-01 경계 이력서 텍스트는 20,000자까지 허용하고 20,001자면 거부한다`() {
        ResumePolicy.textViolation("가".repeat(20_000)).shouldBeNull()
        ResumePolicy.textViolation("가".repeat(20_001)).shouldNotBeNull() shouldContain "20,000자"
    }

    @Test
    fun `REQ-RES-01 앞뒤 공백은 길이에 세지 않고 공백만 있으면 거부한다`() {
        ResumePolicy.textViolation("  " + "가".repeat(20_000) + "\n").shouldBeNull()
        ResumePolicy.textViolation(" \n\t ").shouldNotBeNull()
    }

    @Test
    fun `REQ-RES-01 이모지 같은 보조 평면 문자도 한 글자로 센다`() {
        // 보조 평면 문자(U+1F600)를 코드 포인트로 만든다 (문구 규칙상 소스에 그 문자를 그대로 쓰지 않는다)
        val supplementary = String(Character.toChars(0x1F600))
        ResumePolicy.textViolation(supplementary.repeat(20_000)).shouldBeNull()
        ResumePolicy.textViolation(supplementary.repeat(20_001)).shouldNotBeNull()
    }

    @Test
    fun `REQ-RES-01 제목이 없으면 본문 첫 줄을 40자까지 쓴다`() {
        ResumePolicy.title(null, null, "\n\n백엔드 개발자 김가나의 이력서\n경력") shouldBe "백엔드 개발자 김가나의 이력서"
        ResumePolicy.title(" ", "my-resume.pdf", "본문") shouldBe "my-resume.pdf"
        ResumePolicy.title("내 이력서", "a.pdf", "본문") shouldBe "내 이력서"
        ResumePolicy.title(null, null, "가".repeat(50)).length shouldBe 41 // 40자 + 줄임표
    }
}
