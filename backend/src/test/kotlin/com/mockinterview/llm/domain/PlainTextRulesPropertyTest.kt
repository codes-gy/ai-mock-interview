package com.mockinterview.llm.domain

import io.kotest.matchers.shouldBe
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.choice
import io.kotest.property.arbitrary.element
import io.kotest.property.arbitrary.int
import io.kotest.property.arbitrary.list
import io.kotest.property.arbitrary.map
import io.kotest.property.arbitrary.string
import io.kotest.property.checkAll
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test

/**
 * AI 문장 정리의 속성 (REQ-LLM-07, Issue #87). 한글, 영문, 문장 부호 사이에 금지 문자를 섞은 임의 텍스트로
 * 결과에 금지 문자가 남지 않는지, 두 번 정리해도 같은지, 금지 문자가 없는 문장은 바뀌지 않는지 본다.
 */
class PlainTextRulesPropertyTest {

    private val config = PropTestConfig(iterations = 1000)

    private val forbidden: Arb<Codepoint> = Arb.choice(
        Arb.element(0x00B7, 0x2014, 0x2192, 0xFE0F, 0x200D, 0x2B50, 0x2B06, 0x2B07, 0x2934, 0x2935).map { Codepoint(it) },
        Arb.int(0x1F300..0x1FAFF).map { Codepoint(it) },
        Arb.int(0x2600..0x27BF).map { Codepoint(it) },
        Arb.int(0x1F1E6..0x1F1FF).map { Codepoint(it) },
        Arb.int(0x23E9..0x23FA).map { Codepoint(it) },
    )

    private val ordinary: Arb<Codepoint> = Arb.choice(
        Arb.int(0xAC00..0xD7A3).map { Codepoint(it) }, // 한글 음절
        Codepoint.alphanumeric(),
        Arb.element(" \t\n,.:;()-/[]'\"".map { Codepoint(it.code) }),
    )

    private val mixed = Arb.string(0..60, Arb.choice(ordinary, ordinary, forbidden))
    private val plain = Arb.string(0..60, ordinary)

    @Test
    fun `REQ-LLM-07 정리한 결과에는 금지 문자가 남지 않는다`(): Unit = runBlocking {
        checkAll(config, mixed) { input ->
            PlainTextRules.hasForbidden(PlainTextRules.clean(input)) shouldBe false
        }
        Unit
    }

    @Test
    fun `REQ-LLM-07 두 번 정리해도 결과가 같다`(): Unit = runBlocking {
        checkAll(config, mixed) { input ->
            val once = PlainTextRules.clean(input)
            PlainTextRules.clean(once) shouldBe once
        }
        Unit
    }

    @Test
    fun `REQ-LLM-07 금지 문자가 없는 문장은 앞뒤 공백 정리 말고는 바뀌지 않는다`(): Unit = runBlocking {
        checkAll(config, plain) { input ->
            PlainTextRules.clean(input) shouldBe input.trim()
        }
        Unit
    }

    @Test
    fun `REQ-LLM-07 금지 문자를 지운 자리 말고는 글자를 잃지 않는다`(): Unit = runBlocking {
        // 한글과 영숫자만 세어 보면 정리 전후가 같다 (금지 문자 자리에 쉼표와 공백만 들어간다)
        val words = Arb.list(Arb.string(1..6, Arb.int(0xAC00..0xD7A3).map { Codepoint(it) }), 1..6)
        checkAll(config, words, Arb.list(Arb.string(1..3, forbidden), 5..5)) { parts, seps ->
            val input = parts.mapIndexed { i, w -> w + seps[i % seps.size] }.joinToString("")
            val letters = { s: String -> s.filter { it in '가'..'힣' } }
            letters(PlainTextRules.clean(input)) shouldBe letters(input)
        }
        Unit
    }
}
