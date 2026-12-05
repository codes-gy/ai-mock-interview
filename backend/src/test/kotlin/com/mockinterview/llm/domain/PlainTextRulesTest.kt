package com.mockinterview.llm.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/**
 * AI 문장 정리 규칙 (REQ-LLM-07, Issue #87). 금지 문자는 코드 번호로만 쓴다 (이 파일도 문구 검사 대상이다).
 */
class PlainTextRulesTest {

    private val dot = PlainTextRules.MIDDLE_DOT
    private val dash = PlainTextRules.EM_DASH
    private val arrow = PlainTextRules.ARROW
    private val thumbsUp = String(Character.toChars(0x1F44D))
    private val check = String(Character.toChars(0x2705))
    private val rocket = String(Character.toChars(0x1F680))
    private val star = String(Character.toChars(0x2B50))
    private val variation = "\uFE0F"
    private val zwj = "\u200D"

    private fun clean(text: String) = PlainTextRules.clean(text)

    @Test
    fun `REQ-LLM-07 실제 응답처럼 단어 사이의 가운뎃점은 쉼표로 바꾼다`() {
        clean("주문${dot}결제 API를 설계하고 문제를 발견${dot}정의한다") shouldBe "주문, 결제 API를 설계하고 문제를 발견, 정의한다"
    }

    @Test
    fun `REQ-LLM-07 가운뎃점 앞뒤 공백은 쉼표 뒤 공백 하나로 정리한다`() {
        clean("설계 $dot 구현 \t$dot\t 운영") shouldBe "설계, 구현, 운영"
    }

    @Test
    fun `REQ-LLM-07 긴 대시와 화살표는 쉼표로 바꾼다`() {
        clean("원인 분석 $dash 해결 순서로") shouldBe "원인 분석, 해결 순서로"
        clean("문제 정의${dash}원인") shouldBe "문제 정의, 원인"
        clean("요청 $arrow 캐시 $arrow DB") shouldBe "요청, 캐시, DB"
    }

    @Test
    fun `REQ-LLM-07 이모지는 지우고 양쪽 공백은 하나만 남긴다`() {
        clean("좋은 답변입니다 $thumbsUp 다음은") shouldBe "좋은 답변입니다 다음은"
        clean("좋은 답변입니다$thumbsUp") shouldBe "좋은 답변입니다"
        clean("$check 결과를 수치로 제시함") shouldBe "결과를 수치로 제시함"
        clean("성능 개선${rocket}${rocket} 경험") shouldBe "성능 개선 경험"
    }

    @Test
    fun `REQ-LLM-07 이모지 조합 문자(변형 선택자, 결합자)와 별 기호도 지운다`() {
        clean("협업${star}${variation} 능력") shouldBe "협업 능력"
        clean("팀${thumbsUp}${zwj}${rocket}워크") shouldBe "팀워크"
    }

    @Test
    fun `REQ-LLM-07 줄 맨 앞이나 맨 끝의 기호는 쉼표 없이 지운다`() {
        clean("$dot 첫째 항목\n$dot 둘째 항목") shouldBe "첫째 항목\n둘째 항목"
        clean("결과 $arrow") shouldBe "결과"
        clean("$arrow 다음 단계") shouldBe "다음 단계"
    }

    @Test
    fun `REQ-LLM-07 바꾼 뒤 쉼표가 겹치면 하나로 합친다`() {
        clean("주문, ${dot}결제") shouldBe "주문, 결제"
        clean("주문 $dash, 결제") shouldBe "주문, 결제"
        clean("주문$dot${dot}결제") shouldBe "주문, 결제"
    }

    @Test
    fun `REQ-LLM-07 금지 문자가 없는 문장은 앞뒤 공백만 정리하고 그대로 둔다`() {
        val text = "A/B 테스트에서 p-value 0.05, 3-4분기, x -> y, 1:N 관계를 설명했다\n둘째 줄"
        clean("  $text  ") shouldBe text
    }

    @Test
    fun `REQ-LLM-07 영문 하이픈, 짧은 대시, 한글과 한자는 바꾸지 않는다`() {
        val enDash = '–'
        clean("1${enDash}5점 척도의 協業 능력 $dot 소통") shouldBe "1${enDash}5점 척도의 協業 능력, 소통"
    }

    @Test
    fun `REQ-LLM-07 금지 문자 포함 여부를 plain_text py와 같은 기준으로 판단한다`() {
        PlainTextRules.hasForbidden("일반 문장, 쉼표와 괄호(예시)") shouldBe false
        PlainTextRules.hasForbidden("주문${dot}결제") shouldBe true
        PlainTextRules.hasForbidden("A${dash}B") shouldBe true
        PlainTextRules.hasForbidden("A${arrow}B") shouldBe true
        PlainTextRules.hasForbidden("좋아요$thumbsUp") shouldBe true
        PlainTextRules.hasForbidden(String(Character.toChars(0x23E9))) shouldBe true
        PlainTextRules.hasForbidden(String(Character.toChars(0x1F1F0))) shouldBe true
        PlainTextRules.hasForbidden(String(Character.toChars(0x2934))) shouldBe true
        PlainTextRules.hasForbidden(String(Character.toChars(0x2B06))) shouldBe true
    }

    @Test
    fun `REQ-LLM-07 이모지 범위 경계 바로 바깥의 문자는 금지 문자가 아니다`() {
        // 범위 바로 바깥(0x23E8, 0x23FB, 0x27C0, 0x1F2FF, 0x1FB00)과 0x2600 앞의 도형 기호는 그대로 둔다
        PlainTextRules.hasForbidden(String(Character.toChars(0x23E8))) shouldBe false
        PlainTextRules.hasForbidden(String(Character.toChars(0x23FB))) shouldBe false
        PlainTextRules.hasForbidden(String(Character.toChars(0x25FF))) shouldBe false
        PlainTextRules.hasForbidden(String(Character.toChars(0x27C0))) shouldBe false
        PlainTextRules.hasForbidden(String(Character.toChars(0x2600))) shouldBe true
        PlainTextRules.hasForbidden(String(Character.toChars(0x27BF))) shouldBe true
        PlainTextRules.hasForbidden(String(Character.toChars(0x1F2FF))) shouldBe false
        PlainTextRules.hasForbidden(String(Character.toChars(0x1FB00))) shouldBe false
    }
}
