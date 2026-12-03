package com.mockinterview.llm.domain

/**
 * LLM 호출 실패 분류. `llm_call_logs.error_type`에 그대로 기록된다.
 *
 * [transient]가 true인 오류만 같은 요청을 다시 보낸다 (REQ-LLM-02: 타임아웃, 429, 5xx).
 * 4xx(429 제외), 거절(refusal), 출력 잘림은 다시 보내도 결과가 같으므로 재시도하지 않는다.
 */
enum class LlmErrorType(val transient: Boolean) {
    /** 호출당 타임아웃 초과 */
    TIMEOUT(true),
    /** 429 Too Many Requests */
    RATE_LIMITED(true),
    /** 5xx (529 overloaded 포함) */
    SERVER_ERROR(true),
    /** 연결 실패 등 응답을 받지 못한 네트워크 오류 */
    NETWORK_ERROR(true),
    /** 4xx (429 제외). 요청 자체가 잘못되었거나 인증 실패 */
    CLIENT_ERROR(false),
    /** 모델이 응답을 거절함 (`stop_reason: refusal`) */
    REFUSAL(false),
    /** `max_tokens`에 걸려 출력이 잘림 */
    TRUNCATED(false),
    /** 출력이 작업 스키마를 통과하지 못함 (REQ-LLM-03) */
    SCHEMA_INVALID(false),
    /** 출력 검사(점수 이상, 프롬프트 유출 등)에서 폐기됨 (REQ-INJ-03, 04) */
    OUTPUT_REJECTED(false),
    /** 분류할 수 없는 오류 */
    UNKNOWN(false),
}
