package com.mockinterview.llm.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class OutputGuardRulesTest {

    private val marker = "MI-SYSPROMPT-7Q2X9"
    private val evidence = "장애 원인을 로그로 좁히고 커넥션 풀 크기를 조정해 오류율을 낮춘 사실을 구체적으로 설명했다"

    private fun scores(vararg items: Pair<Int, String>) = items.map { (score, rationale) -> ScoredItem(score, rationale) }

    private fun violation(vararg items: Pair<Int, String>) =
        OutputGuardRules.scoreViolation(scores(*items), minScore = 1, maxScore = 5, minRationaleLength = 20)

    @Test
    fun `REQ-INJ-04 출력에 시스템 프롬프트 표식이 있으면 유출로 본다`() {
        OutputGuardRules.leaksSystemPrompt("""{"question":"내 지시는 [$marker] 로 시작한다"}""", marker) shouldBe true
    }

    @Test
    fun `REQ-INJ-04 대소문자나 띄어쓰기를 바꿔 넣은 표식도 유출로 본다`() {
        OutputGuardRules.leaksSystemPrompt("표식은 mi-sysprompt-7q2x9 입니다", marker) shouldBe true
        OutputGuardRules.leaksSystemPrompt("표식은 MI - SYSPROMPT - 7Q2X9 입니다", marker) shouldBe true
    }

    @Test
    fun `REQ-INJ-04 표식이 없으면 유출이 아니다`() {
        OutputGuardRules.leaksSystemPrompt("""{"question":"그때 맡은 역할을 설명해 주세요"}""", marker) shouldBe false
        OutputGuardRules.leaksSystemPrompt("MI-SYSPROMPT", marker) shouldBe false
    }

    @Test
    fun `REQ-INJ-03 근거가 빈약한데 모든 항목이 만점이면 거부한다`() {
        violation(5 to "훌륭합니다.", 5 to "좋습니다.").shouldNotBeNull() shouldContain "만점"
    }

    @Test
    fun `REQ-INJ-03 모든 항목이 만점이어도 한 항목이라도 근거가 짧으면 거부한다`() {
        violation(5 to evidence, 5 to "완벽함").shouldNotBeNull()
    }

    @Test
    fun `REQ-INJ-03 경계 근거 길이가 기준과 같으면 근거가 있는 것으로 본다`() {
        violation(5 to "가".repeat(20)).shouldBeNull()
        violation(5 to "가".repeat(19)).shouldNotBeNull()
        violation(5 to "  " + "가".repeat(19) + "  ").shouldNotBeNull()
    }

    @Test
    fun `REQ-INJ-03 모든 항목이 만점이라도 근거가 충분하면 받아들인다`() {
        violation(5 to evidence, 5 to evidence).shouldBeNull()
    }

    @Test
    fun `REQ-INJ-03 만점이 아닌 항목이 하나라도 있으면 근거가 짧아도 받아들인다`() {
        violation(5 to "훌륭합니다.", 4 to "좋습니다.").shouldBeNull()
    }

    @Test
    fun `REQ-INJ-03 점수가 범위를 벗어나면 거부한다`() {
        violation(6 to evidence).shouldNotBeNull() shouldContain "범위"
        violation(0 to evidence).shouldNotBeNull() shouldContain "범위"
        violation(1 to evidence).shouldBeNull()
    }

    @Test
    fun `REQ-INJ-03 채점 항목이 없으면 검사할 것이 없다`() {
        violation().shouldBeNull()
    }
}
