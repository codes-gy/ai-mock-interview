package com.mockinterview.privacy.domain

import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.property.Arb
import io.kotest.property.PropTestConfig
import io.kotest.property.arbitrary.Codepoint
import io.kotest.property.arbitrary.alphanumeric
import io.kotest.property.arbitrary.bind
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
 * 마스킹의 속성 (테스트 전략 2장 "마스킹 후 개인정보 패턴이 남지 않음").
 * 임의 텍스트 사이에 만든 전화번호, 이메일을 넣고 결과에 원래 값이 남지 않는지, 두 번 마스킹해도 같은지 본다.
 */
class PiiMaskerPropertyTest {

    private val config = PropTestConfig(iterations = 500)

    private fun digits(n: Int) = Arb.list(Arb.int(0..9), n..n).map { it.joinToString("") }

    private val separator = Arb.element("-", " ", ".", "")

    private val mobile: Arb<String> = Arb.bind(
        Arb.element("010", "011", "016", "017", "018", "019", "+82 10", "+82-10", "+8210", "+82 010"),
        Arb.choice(digits(3), digits(4)),
        digits(4),
        separator,
    ) { prefix, middle, last, sep -> "$prefix$sep$middle$sep$last" }

    private val landline: Arb<String> = Arb.bind(
        Arb.element("02", "031", "032", "033", "041", "042", "043", "051", "052", "053", "054", "055", "061", "062", "063", "064", "070"),
        Arb.choice(digits(3), digits(4)),
        digits(4),
        Arb.element("-", " ", "."),
    ) { area, middle, last, sep -> "$area$sep$middle$sep$last" }

    private val phone = Arb.choice(mobile, landline)

    private val localPart = Arb.bind(
        Arb.string(1..8, Codepoint.alphanumeric()),
        Arb.list(Arb.bind(Arb.element(".", "+", "_", "-"), Arb.string(1..5, Codepoint.alphanumeric())) { s, w -> s + w }, 0..2),
    ) { head, tail -> head + tail.joinToString("") }

    private val domain = Arb.bind(
        Arb.list(Arb.string(1..8, Codepoint.alphanumeric()), 1..3),
        Arb.element("com", "net", "kr", "co.kr", "io", "org"),
    ) { labels, tld -> labels.joinToString(".") + "." + tld }

    private val email = Arb.bind(localPart, domain) { l, d -> "$l@$d" }

    /** 한글, 영문, 숫자, 문장 부호가 섞인 임의 텍스트 */
    private val filler: Arb<String> = Arb.string(
        0..30,
        Arb.choice(
            Arb.int(0xAC00..0xD7A3).map { Codepoint(it) }, // 한글 음절
            Codepoint.alphanumeric(),
            Arb.element(" \n,.:()-@+".map { Codepoint(it.code) }),
        ),
    )

    @Test
    fun `REQ-PII-02 임의 텍스트 사이에 넣은 전화번호는 마스킹 결과에 남지 않는다`(): Unit = runBlocking {
        checkAll(config, filler, phone, filler) { before, value, after ->
            val masked = PiiMasker.mask("$before $value $after")
            masked shouldNotContain value
        }
        Unit
    }

    @Test
    fun `REQ-PII-03 임의 텍스트 사이에 넣은 이메일은 마스킹 결과에 남지 않는다`(): Unit = runBlocking {
        checkAll(config, filler, email, filler) { before, value, after ->
            val masked = PiiMasker.mask("$before $value $after")
            masked shouldNotContain value
        }
        Unit
    }

    @Test
    fun `REQ-PII-01 전화번호와 이메일을 여러 개 섞어 넣어도 원래 값이 하나도 남지 않는다`(): Unit = runBlocking {
        checkAll(config, Arb.list(Arb.bind(filler, Arb.choice(phone, email)) { f, v -> f to v }, 1..5)) { parts ->
            val masked = PiiMasker.mask(parts.joinToString(" ") { (f, v) -> "$f $v" })
            parts.forEach { (_, v) -> masked shouldNotContain v }
        }
        Unit
    }

    @Test
    fun `REQ-PII-01 마스킹을 두 번 해도 결과가 같다`(): Unit = runBlocking {
        val text = Arb.list(Arb.choice(filler, phone, email, Arb.element("이름: 홍길동", "900101-1234567", "서울 강남구 역삼동 12")), 0..6)
            .map { it.joinToString(" ") }
        checkAll(config, text) { input ->
            val once = PiiMasker.mask(input)
            PiiMasker.mask(once) shouldBe once
        }
        Unit
    }
}
