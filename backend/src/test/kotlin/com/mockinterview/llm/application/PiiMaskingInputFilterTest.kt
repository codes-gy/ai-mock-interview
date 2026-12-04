package com.mockinterview.llm.application

import com.mockinterview.llm.application.pipeline.LlmFilterOrder
import com.mockinterview.llm.application.pipeline.PiiMaskingInputFilter
import com.mockinterview.llm.application.task.LlmDataSegment
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.privacy.application.PiiMaskingService
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.ints.shouldBeLessThan
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class PiiMaskingInputFilterTest {

    private val filter = PiiMaskingInputFilter(PiiMaskingService())

    @Test
    fun `REQ-PII-01 마스킹 필터는 데이터 영역의 텍스트만 가리고 영역 이름과 순서는 그대로 둔다`() {
        val result = filter.filter(
            LlmTaskType.QUESTION_GENERATION,
            listOf(LlmDataSegment("resume", "이름: 홍길동 010-1234-5678"), LlmDataSegment("job_posting", "담당 홍길동, hr@example.com")),
            LlmCallContext(userId = 1L),
        )

        result shouldContainExactly listOf(
            LlmDataSegment("resume", "이름: [이름] [전화번호]"),
            LlmDataSegment("job_posting", "담당 [이름], [이메일]"),
        )
    }

    @Test
    fun `REQ-PII-01 마스킹 필터는 인젝션 방어 필터보다 먼저 실행된다 (ADR-004)`() {
        filter.order shouldBe LlmFilterOrder.PII_MASKING
        LlmFilterOrder.PII_MASKING shouldBeLessThan LlmFilterOrder.INJECTION_GUARD
    }
}
