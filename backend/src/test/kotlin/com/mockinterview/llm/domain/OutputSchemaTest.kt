package com.mockinterview.llm.domain

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import tools.jackson.databind.json.JsonMapper

class OutputSchemaTest {

    private val json = JsonMapper.builder().build()

    private val schema = OutputSchema.Obj(
        mapOf(
            "score" to OutputSchema.Int32(1, 5),
            "tags" to OutputSchema.Arr(OutputSchema.Str(maxLength = 5), minItems = 1, maxItems = 2),
        ),
    )

    private fun errors(text: String) = schema.validate(json.readTree(text))

    @Test
    fun `REQ-LLM-03 스키마에 맞는 출력은 통과한다`() {
        errors("""{"score": 3, "tags": ["a"]}""").shouldBeEmpty()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            """{"score": 0, "tags": ["a"]}""",
            """{"score": 6, "tags": ["a"]}""",
            """{"score": 3.5, "tags": ["a"]}""",
            """{"score": "4", "tags": ["a"]}""",
            """{"score": "4점", "tags": ["a"]}""",
            """{"score": null, "tags": ["a"]}""",
            """{"tags": ["a"]}""",
            """{"score": 3, "tags": ["a"], "extra": 1}""",
            """{"score": 3, "tags": []}""",
            """{"score": 3, "tags": ["a", "b", "c"]}""",
            """{"score": 3, "tags": ["toolong"]}""",
            """{"score": 3, "tags": ["  "]}""",
            """{"score": 3, "tags": [1]}""",
            """[]""",
        ],
    )
    fun `REQ-LLM-03 스키마를 어긴 출력은 거부한다`(text: String) {
        errors(text).shouldNotBeEmpty()
    }

    @Test
    fun `REQ-LLM-03 구조화된 출력용 JSON 스키마는 지원되지 않는 제약 없이 만들어진다`() {
        val generated = schema.toJsonSchema()
        generated["type"] shouldBe "object"
        generated["additionalProperties"] shouldBe false
        generated["required"] shouldBe listOf("score", "tags")
        val text = json.writeValueAsString(generated)
        listOf("minimum", "maximum", "minLength", "maxLength", "minItems", "maxItems").forEach {
            text.contains("\"$it\"") shouldBe false
        }
    }
}
