package com.mockinterview.llm.application.task

import com.mockinterview.llm.domain.OutputSchema
import tools.jackson.databind.JsonNode

/** LLM 작업 종류. `llm_call_logs.task`와 설정 키(`app.llm.tasks.<key>`)에 쓴다. */
enum class LlmTaskType(val key: String) {
    COMPETENCY_EXTRACTION("competency-extraction"),
    QUESTION_GENERATION("question-generation"),
    FOLLOW_UP_QUESTION("follow-up-question"),
    ANSWER_SCORING("answer-scoring"),
    EXPERIENCE_EXTRACTION("experience-extraction"),
    GAP_ANALYSIS("gap-analysis"),
}

/**
 * 작업 정의 하나 = 입력 타입 + 프롬프트(버전 포함) + 출력 스키마 + 출력 변환.
 *
 * 프롬프트를 바꾸면 [promptVersion]을 올린다. 호출 기록(REQ-LLM-05)으로 버전별 실패율을 비교할 수 있다.
 */
interface LlmTask<I : Any, O : Any> {
    val type: LlmTaskType
    val promptVersion: String

    /** 시스템 지시 중 작업별 부분. 공통 머리말과 표식은 [PromptBuilder]가 붙인다. */
    val instructions: String

    val outputSchema: OutputSchema

    /**
     * 사용자가 쓴 텍스트(공고, 이력서, 답변 등). 게이트웨이의 입력 필터(마스킹, 인젝션 방어)를 거친 뒤
     * 구분자로 감싼 데이터 영역에만 들어간다 (REQ-PII-01, REQ-INJ-01).
     */
    fun userData(input: I): List<LlmDataSegment>

    /** 사용자 텍스트가 아닌 작업 매개변수(질문 수, 직무, 연차 등). 프롬프트에 그대로 들어간다. */
    fun parameters(input: I): Map<String, Any?> = emptyMap()

    /**
     * 스키마는 통과했지만 입력과 맞지 않는 출력(질문 수 불일치, 없는 역량 참조 등)을 찾는다.
     * 위반이 있으면 스키마 실패와 같게 처리한다 (1회 재요청).
     */
    fun consistencyErrors(input: I, output: O): List<String> = emptyList()

    /** [outputSchema] 검증을 통과한 JSON을 결과 타입으로 바꾼다. */
    fun toOutput(json: JsonNode): O

    /**
     * 화면에 보일 AI 문장 필드에 문구 규칙([com.mockinterview.llm.domain.PlainTextRules.clean])을 적용한 결과 (REQ-LLM-07, Issue #87).
     * 게이트웨이가 [toOutput] 직후, [consistencyErrors] 전에 부른다.
     * 다른 값과 맞춰 보는 참조 필드(역량 이름 참조, 질문 번호, 출처)는 바꾸지 않는다. 사용자 입력은 여기까지 오지 않는다.
     * 새 작업을 만들 때 어느 필드가 AI 문장인지 반드시 정하도록 기본 구현을 두지 않는다.
     */
    fun withPlainText(output: O): O
}

/** 데이터 영역에 들어갈 사용자 텍스트 한 덩어리. [name]은 영문 식별자(`job_posting`, `answer` 등). */
data class LlmDataSegment(val name: String, val text: String)
