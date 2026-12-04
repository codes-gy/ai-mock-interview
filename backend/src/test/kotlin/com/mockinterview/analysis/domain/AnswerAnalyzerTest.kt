package com.mockinterview.analysis.domain

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal

/** 답변 분석 지표 (REQ-ANA-01~04). LLM을 쓰지 않는 순수 함수다 */
class AnswerAnalyzerTest {

    private fun analyze(text: String) = AnswerAnalyzer.analyze(text)

    // ───────────── REQ-ANA-01 길이 ─────────────

    @Test
    fun `REQ-ANA-01 공백을 뺀 글자 수, 문장 수, 평균 문장 길이를 센다`() {
        val m = analyze("저는 캐시를 도입했습니다. 응답 시간이 줄었습니다!\n다음에는 지표를 먼저 보겠습니다?")

        m.charCount shouldBe "저는캐시를도입했습니다.응답시간이줄었습니다!다음에는지표를먼저보겠습니다?".length
        m.sentenceCount shouldBe 3
        m.averageSentenceLength shouldBe BigDecimal("12.7") // 38자 / 3문장
    }

    @Test
    fun `REQ-ANA-01 마침표 없이 끝난 마지막 문장도 한 문장이고, 연속된 문장 부호는 한 번만 나눈다`() {
        analyze("첫 문장입니다... 두 번째 문장").sentenceCount shouldBe 2
        analyze("한 문장").sentenceCount shouldBe 1
    }

    @Test
    fun `REQ-ANA-01 평균 문장 길이는 소수 첫째 자리에서 반올림한다`() {
        analyze("가나다. 라마바사.").averageSentenceLength shouldBe BigDecimal("4.5") // 9자 / 2
        analyze("가. 나. 다라마.").averageSentenceLength shouldBe BigDecimal("2.7") // 8자 / 3 = 2.666
        analyze("가. 나. 다. 라마.").averageSentenceLength shouldBe BigDecimal("2.3") // 9자 / 4 = 2.25, HALF_UP
    }

    @Test
    fun `REQ-ANA-01 이모지 같은 보조 평면 문자도 한 글자로 센다`() {
        analyze(String(Character.toChars(0x1F600)) + "좋아요").charCount shouldBe 4
    }

    @ParameterizedTest(name = "{0}자는 {1}")
    @CsvSource("299, SHORT", "300, OK", "1200, OK", "1201, LONG", "0, SHORT")
    fun `REQ-ANA-01 권장 범위 300–1,200자를 벗어나면 짧음 또는 김`(length: Int, status: LengthStatus) {
        analyze("가".repeat(length)).lengthStatus shouldBe status
    }

    @Test
    fun `REQ-ANA-01 공백은 길이에 세지 않는다 - 공백을 넣어 300자를 넘겨도 짧음`() {
        analyze("가 ".repeat(299)).lengthStatus shouldBe LengthStatus.SHORT
    }

    @Test
    fun `REQ-ANA-01 빈 답변(건너뛰기)은 모두 0이고 짧음이며 STAR 요소는 모두 빠졌다`() {
        listOf("", "   \n ").forEach {
            val m = analyze(it)
            m.charCount shouldBe 0
            m.sentenceCount shouldBe 0
            m.averageSentenceLength shouldBe BigDecimal("0.0")
            m.lengthStatus shouldBe LengthStatus.SHORT
            m.fillerCounts shouldBe emptyMap()
            m.quantitativeCount shouldBe 0
            m.star.missing shouldBe StarElement.entries
        }
    }

    // ───────────── REQ-ANA-02 습관어 ─────────────

    @Test
    fun `REQ-ANA-02 습관어 목록의 등장 횟수를 센다`() {
        val m = analyze("음, 그러니까 약간 뭔가 사실 어 그런 상황이었습니다. 음... 그러니까요.")

        m.fillerCounts shouldBe mapOf("음" to 2, "어" to 1, "그러니까" to 2, "약간" to 1, "뭔가" to 1, "사실" to 1)
        m.fillerTotal shouldBe 8
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = ["사실상 불가능했습니다", "음식 배달 서비스였습니다", "어떻게 할지 정했습니다", "음성 인식을 붙였습니다", "약간씩이 아니라", "뭔가요라고 묻는", "어린이 대상", "그러니까는커녕"])
    fun `REQ-ANA-02 단어 일부만 겹치는 것은 습관어가 아니다`(text: String) {
        analyze(text).fillerCounts shouldBe emptyMap()
    }

    @Test
    fun `REQ-ANA-02 사실상과 음식은 세지 않고 같은 문장의 진짜 습관어만 센다`() {
        analyze("사실 그건 사실상 어려웠고, 음 음식 주문이 몰렸습니다").fillerCounts shouldBe mapOf("사실" to 1, "음" to 1)
    }

    @Test
    fun `REQ-ANA-02 습관어 뒤에 붙은 은, 는, 요와 문장 부호는 습관어로 본다`() {
        analyze("사실은 약간은 그러니까요, 음~ 어...").fillerCounts shouldBe mapOf("사실" to 1, "약간" to 1, "그러니까" to 1, "음" to 1, "어" to 1)
    }

    // ───────────── REQ-ANA-03 STAR ─────────────

    @Test
    fun `REQ-ANA-03 상황, 과제, 행동, 결과 신호가 모두 있으면 빠진 요소가 없다`() {
        val m = analyze("당시 주문 서비스가 느린 상황이었습니다. 제가 맡은 목표는 응답 시간 단축이었습니다. 캐시를 도입했습니다. 그 결과 응답 시간이 줄었습니다.")

        m.star.present shouldBe StarElement.entries
        m.star.missing.shouldBeEmpty()
    }

    @Test
    fun `REQ-ANA-03 결과 신호가 없으면 결과가 빠졌다고 안내한다`() {
        val m = analyze("당시 주문 서비스가 느렸고 제가 맡은 역할은 개선이었습니다. 캐시를 도입했습니다.")

        m.star.missing shouldBe listOf(StarElement.RESULT)
        StarElement.RESULT.guide shouldBe "결과: 행동으로 무엇이 달라졌는지 수치나 변화로 말해 보세요."
    }

    @Test
    fun `REQ-ANA-03 신호가 하나도 없으면 네 요소가 모두 빠졌다`() {
        analyze("잘 모르겠습니다.").star.missing shouldBe listOf(StarElement.SITUATION, StarElement.TASK, StarElement.ACTION, StarElement.RESULT)
    }

    // ───────────── REQ-ANA-04 정량 근거 ─────────────

    @Test
    fun `REQ-ANA-04 수치와 단위 사용 횟수를 센다`() {
        analyze("응답 시간을 40% 줄이고 200ms에서 120 ms로, 5명이 3배 많은 1,200건을 처리했습니다").quantitativeCount shouldBe 6
    }

    @Test
    fun `REQ-ANA-04 단위 없는 숫자와 숫자 없는 단위는 세지 않는다`() {
        analyze("2023년이 아니라 버전 3에서 명확히 배웠습니다").quantitativeCount shouldBe 1 // 2023년만
        analyze("몇 명이 퍼센트를 물었습니다").quantitativeCount shouldBe 0
        analyze("버전 3에서 배웠습니다").quantitativeCount shouldBe 0
    }

    @Test
    fun `REQ-ANA-04 소수와 퍼센트 단어도 수치로 센다`() {
        analyze("오류율을 0.5퍼센트로, 처리량을 1.5배로").quantitativeCount shouldBe 2
    }
}

class MetricsSummaryTest {
    @Test
    fun `REQ-ANA-01 REQ-ANA-02 REQ-ANA-04 여러 답변의 지표를 합치고 평균 글자 수를 낸다`() {
        val a = AnswerAnalyzer.analyze("음 사실 당시 상황에서 40% 줄였습니다.")
        val b = AnswerAnalyzer.analyze("음, 3명이 도입했습니다.")

        val s = MetricsSummary.of(listOf(a, b))

        s.answerCount shouldBe 2
        s.averageCharCount shouldBe BigDecimal(a.charCount + b.charCount).divide(BigDecimal(2), 1, java.math.RoundingMode.HALF_UP)
        s.fillerCounts shouldBe mapOf("음" to 2, "사실" to 1)
        s.fillerTotal shouldBe 3
        s.quantitativeCount shouldBe 2
        s.shortCount shouldBe 2
        s.starMissingCounts[StarElement.TASK] shouldBe 2
        s.starMissingCounts[StarElement.RESULT] shouldBe 1
    }

    @Test
    fun `REQ-ANA-01 답변이 하나도 없으면 0이다`() {
        val s = MetricsSummary.of(emptyList())
        s.answerCount shouldBe 0
        s.averageCharCount shouldBe BigDecimal("0.0")
        s.fillerCounts shouldBe emptyMap()
    }
}
