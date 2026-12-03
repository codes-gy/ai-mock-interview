package com.mockinterview.llm.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.domain.LlmErrorType

/**
 * 재시도와 재요청을 모두 써도 LLM 작업이 끝내 실패했다 (REQ-LLM-02, 03의 최종 실패).
 *
 * 호출한 모듈은 이 예외를 받아 보상한다. 예: 질문 생성이 실패하면 면접 `FAILED` + 이용권 환불 (REQ-LLM-04),
 * 채점이 실패하면 리포트 `EVAL_FAILED` (REQ-EVAL-05). 잡지 않으면 503 `LLM_UNAVAILABLE`로 응답한다.
 */
class LlmUnavailableException(
    val task: LlmTaskType,
    val reason: LlmErrorType,
    cause: Throwable? = null,
) : BusinessException(ErrorCode.LLM_UNAVAILABLE) {
    init {
        cause?.let { initCause(it) }
    }
}
