package com.mockinterview.jobposting.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

/** REQ-JD-01 공고 URL 입력 규칙 */
class PostingUrlPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = ["https://www.wanted.co.kr/wd/12345", "http://jobs.example.com/posting?id=1", "  https://example.com/a  "])
    fun `REQ-JD-01 http와 https 공고 주소를 받는다 (앞뒤 공백은 뺀다)`(url: String) {
        PostingUrlPolicy.violation(url).shouldBeNull()
        PostingUrlPolicy.normalize(url) shouldBe url.trim()
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "   ", "ftp://example.com/a", "javascript:alert(1)", "file:///etc/passwd", "example.com/posting", "https:///no-host", "https://user:pass@example.com/a"])
    fun `REQ-JD-01 주소가 없거나 http, https가 아니거나 호스트가 없거나 계정 정보가 든 주소는 거부한다`(url: String) {
        PostingUrlPolicy.violation(url).shouldNotBeNull()
    }

    @Test
    fun `REQ-JD-01 경계 주소는 2,048자까지 받는다`() {
        val base = "https://example.com/"
        PostingUrlPolicy.violation(base + "a".repeat(PostingUrlPolicy.MAX_LENGTH - base.length)).shouldBeNull()
        PostingUrlPolicy.violation(base + "a".repeat(PostingUrlPolicy.MAX_LENGTH - base.length + 1)) shouldBe PostingUrlPolicy.LENGTH_MESSAGE
    }

    @Test
    fun `REQ-JD-01 null은 주소를 입력하지 않은 것이다`() {
        PostingUrlPolicy.violation(null) shouldBe PostingUrlPolicy.REQUIRED_MESSAGE
    }
}
