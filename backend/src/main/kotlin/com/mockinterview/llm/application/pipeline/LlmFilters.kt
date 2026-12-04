package com.mockinterview.llm.application.pipeline

import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.task.LlmDataSegment
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.privacy.application.PiiMaskingService
import org.springframework.core.Ordered
import org.springframework.stereotype.Component

/**
 * 프롬프트를 만들기 전에 사용자 텍스트를 바꾸는 단계 (아키텍처 설계서 3.3절 1–2단계).
 * 게이트웨이는 [getOrder] 오름차순으로 모두 적용한다. 빈으로 등록하면 자동으로 끼어든다.
 */
interface LlmInputFilter : Ordered {
    fun filter(task: LlmTaskType, data: List<LlmDataSegment>, context: LlmCallContext): List<LlmDataSegment>
}

/**
 * 스키마 검증을 통과한 출력을 검사하는 단계 (3.3절 6단계). 거부하면 게이트웨이가 1회 다시 요청한다.
 * 게이트웨이는 [getOrder] 오름차순으로 모두 적용한다.
 */
interface LlmOutputFilter : Ordered {
    fun inspect(task: LlmTaskType, output: Any, rawText: String, context: LlmCallContext): OutputVerdict
}

sealed interface OutputVerdict {
    data object Accept : OutputVerdict
    data class Reject(val reason: String) : OutputVerdict
}

/** 필터 순서. 마스킹이 반드시 인젝션 검사보다 먼저다 (ADR-004). */
object LlmFilterOrder {
    const val PII_MASKING = 100
    const val INJECTION_GUARD = 200
    const val OUTPUT_GUARD = 100
}

/**
 * 1단계 개인정보 마스킹 (REQ-PII-01부터 06까지). 규칙은 privacy 모듈의 [PiiMaskingService]에 있다.
 * 데이터 영역을 한꺼번에 넘겨서 한 영역의 이름 항목에서 찾은 이름을 다른 영역에서도 가리게 한다.
 */
@Component
class PiiMaskingInputFilter(private val masking: PiiMaskingService) : LlmInputFilter {
    override fun getOrder() = LlmFilterOrder.PII_MASKING
    override fun filter(task: LlmTaskType, data: List<LlmDataSegment>, context: LlmCallContext): List<LlmDataSegment> =
        data.zip(masking.maskAll(data.map { it.text })) { segment, masked -> segment.copy(text = masked) }
}

/**
 * 2단계 인젝션 방어 자리 (REQ-INJ-02). **Issue #6에서 구현한다.** 지금은 그대로 통과시킨다.
 */
@Component
class InjectionGuardInputFilter : LlmInputFilter {
    override fun getOrder() = LlmFilterOrder.INJECTION_GUARD
    override fun filter(task: LlmTaskType, data: List<LlmDataSegment>, context: LlmCallContext) = data
}

/**
 * 6단계 출력 검사 자리 (REQ-INJ-03 전 항목 만점, REQ-INJ-04 시스템 프롬프트 표식 유출). **Issue #6에서 구현한다.**
 * 지금은 모두 받아들인다.
 */
@Component
class OutputGuardFilter : LlmOutputFilter {
    override fun getOrder() = LlmFilterOrder.OUTPUT_GUARD
    override fun inspect(task: LlmTaskType, output: Any, rawText: String, context: LlmCallContext) = OutputVerdict.Accept
}
