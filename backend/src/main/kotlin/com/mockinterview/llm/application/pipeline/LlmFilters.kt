package com.mockinterview.llm.application.pipeline

import com.mockinterview.llm.application.InjectionGuard
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmProperties
import com.mockinterview.llm.application.task.AnswerScoringOutput
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.application.task.LlmDataSegment
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.application.task.PromptBuilder
import com.mockinterview.llm.domain.OutputGuardRules
import com.mockinterview.llm.domain.ScoredItem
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
 * 스키마 검증을 통과한 출력을 검사하는 단계 (3.3절 6단계). 거부하면 게이트웨이가 스키마 실패와 같은 횟수만큼 다시 요청한다.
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
 * 2단계 인젝션 방어 (REQ-INJ-02). 마스킹이 끝난 데이터 영역에서 공격 문장을 [InjectionGuard]로 무력화하고
 * 탐지 기록(`injection_events`)을 남긴다. 영역 이름과 순서는 바꾸지 않는다.
 */
@Component
class InjectionGuardInputFilter(private val guard: InjectionGuard) : LlmInputFilter {
    override fun getOrder() = LlmFilterOrder.INJECTION_GUARD
    override fun filter(task: LlmTaskType, data: List<LlmDataSegment>, context: LlmCallContext): List<LlmDataSegment> =
        data.map { it.copy(text = guard.neutralize(it.name, it.text, context)) }
}

/**
 * 6단계 출력 검사 (REQ-INJ-03, 04). 규칙은 [OutputGuardRules]에 있다.
 * - 모든 작업: 출력에 [PromptBuilder.SYSTEM_PROMPT_MARKER]가 있으면 폐기한다
 * - 채점: 점수가 범위를 벗어나거나 근거 없이 모든 항목이 만점이면 거부한다
 *
 * 거부하면 게이트웨이가 스키마 실패와 같은 횟수([LlmProperties.schemaRetries])만큼 다시 요청한다.
 */
@Component
class OutputGuardFilter(private val properties: LlmProperties) : LlmOutputFilter {
    override fun getOrder() = LlmFilterOrder.OUTPUT_GUARD
    override fun inspect(task: LlmTaskType, output: Any, rawText: String, context: LlmCallContext): OutputVerdict {
        if (OutputGuardRules.leaksSystemPrompt(rawText, PromptBuilder.SYSTEM_PROMPT_MARKER)) {
            return OutputVerdict.Reject("시스템 프롬프트 표식이 출력에 포함되었습니다")
        }
        if (output is AnswerScoringOutput) {
            val violation = OutputGuardRules.scoreViolation(
                output.scores.map { ScoredItem(it.score, it.rationale) },
                minScore = AnswerScoringTask.MIN_SCORE,
                maxScore = AnswerScoringTask.MAX_SCORE,
                minRationaleLength = properties.outputGuard.minPerfectRationaleLength,
            )
            if (violation != null) return OutputVerdict.Reject(violation)
        }
        return OutputVerdict.Accept
    }
}
