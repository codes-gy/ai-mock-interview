package com.mockinterview.common.events

import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class TextChunksTest {

    @Test
    fun `REQ-RT-01 조각을 순서대로 이으면 원문과 같다`() {
        val text = "가장 어려웠던 장애를 어떻게 해결했는지 구체적으로 설명해 주세요."

        val chunks = TextChunks.split(text, 6)

        chunks.joinToString("") shouldBe text
        chunks.dropLast(1).forEach { it.codePointCount(0, it.length) shouldBe 6 }
    }

    @Test
    fun `REQ-RT-01 경계 길이가 조각 크기와 같으면 한 조각, 하나 더 길면 두 조각이다`() {
        TextChunks.split("가".repeat(6), 6) shouldContainExactly listOf("가".repeat(6))
        TextChunks.split("가".repeat(7), 6) shouldContainExactly listOf("가".repeat(6), "가")
    }

    @Test
    fun `REQ-RT-01 보조 평면 문자를 둘로 쪼개지 않는다`() {
        // 보조 평면 문자(U+1F600)를 코드 포인트로 만든다 (문구 규칙상 소스에 그 문자를 그대로 쓰지 않는다)
        val supplementary = String(Character.toChars(0x1F600))
        val text = "a$supplementary${supplementary}b"

        val chunks = TextChunks.split(text, 2)

        chunks shouldContainExactly listOf("a$supplementary", "${supplementary}b")
    }

    @Test
    fun `REQ-RT-01 빈 문자열은 빈 조각 하나이고 조각 크기는 1 이상이어야 한다`() {
        TextChunks.split("", 6) shouldContainExactly listOf("")
        runCatching { TextChunks.split("abc", 0) }.isFailure shouldBe true
    }
}
