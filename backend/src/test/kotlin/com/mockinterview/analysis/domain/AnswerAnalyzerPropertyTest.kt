package com.mockinterview.analysis.domain

import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/** 답변 지표의 속성 (REQ-ANA-05 결정성, 테스트 전략 3장 "답변 지표의 결정성"). 시드는 실패 시 kotest가 출력한다 */
class AnswerAnalyzerPropertyTest {

    private val config = PropTestConfig(iterations = 500)

    /** 습관어, 신호 키워드, 수치, 문장 부호, 공백, 임의 문자열을 섞은 답변 */
    private val answer: Arb<String> = Arb.list(
        Arb.element(
            AnswerAnalyzer.FILLERS + AnswerAnalyzer.STAR_SIGNALS.values.flatten() +
                listOf("사실상", "음식", "어떻게", "40%", "200 ms", "1,200건", "3배", ".", "!", "?", "\n", " ", "  ", "~", "...", "은", "요"),
        ),
        0..60,
    ).map { it.joinToString("") }

    @Test
    fun `REQ-ANA-05 같은 입력에는 항상 같은 결과를 낸다`(): Unit = runBlocking {
        checkAll(config, answer) { text ->
            AnswerAnalyzer.analyze(text) shouldBe AnswerAnalyzer.analyze(String(text.toCharArray()))
        }
        checkAll(config, Arb.string(0..300)) { text ->
            AnswerAnalyzer.analyze(text) shouldBe AnswerAnalyzer.analyze(text)
        }
    }

    @Test
    fun `REQ-ANA-01 REQ-ANA-05 글자 수는 공백을 넣거나 빼도 같고 문장 수는 글자 수를 넘지 않는다`(): Unit = runBlocking {
        checkAll(config, answer) { text ->
            val m = AnswerAnalyzer.analyze(text)
            AnswerAnalyzer.analyze(text.replace(" ", "")).charCount shouldBe m.charCount
            AnswerAnalyzer.analyze(text.replace(" ", "   ")).charCount shouldBe m.charCount
            m.sentenceCount shouldBeLessThanOrEqual m.charCount
            m.sentenceCount shouldBeGreaterThanOrEqual 0
            m.lengthStatus shouldBe AnswerAnalyzer.lengthStatus(m.charCount)
        }
    }

    @Test
    fun `REQ-ANA-02 REQ-ANA-03 답변 뒤에 글을 덧붙여도 습관어 수와 STAR 요소는 줄지 않는다`(): Unit = runBlocking {
        checkAll(config, answer, answer) { a, b ->
            val before = AnswerAnalyzer.analyze(a)
            val after = AnswerAnalyzer.analyze("$a\n$b")
            after.fillerTotal shouldBeGreaterThanOrEqual before.fillerTotal
            after.star.present shouldContainAll before.star.present
            after.quantitativeCount shouldBeGreaterThanOrEqual before.quantitativeCount
        }
    }
}
