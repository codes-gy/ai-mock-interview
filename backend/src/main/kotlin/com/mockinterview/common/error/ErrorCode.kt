package com.mockinterview.common.error

import org.springframework.http.HttpStatus

/** 오류 응답의 `code` 값. 프론트엔드는 이 값으로 화면 메시지를 고른다. (아키텍처 설계서 3.5절) */
enum class ErrorCode(val status: HttpStatus, val title: String) {
    VALIDATION_FAILED(HttpStatus.BAD_REQUEST, "입력값이 올바르지 않습니다"),
    UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "로그인이 필요합니다"),
    CREDIT_INSUFFICIENT(HttpStatus.PAYMENT_REQUIRED, "이용권이 부족합니다"),
    PAYMENT_DECLINED(HttpStatus.PAYMENT_REQUIRED, "결제가 거절되었습니다"),
    FORBIDDEN(HttpStatus.FORBIDDEN, "권한이 없습니다"),
    NOT_FOUND(HttpStatus.NOT_FOUND, "대상을 찾을 수 없습니다"),
    INVALID_STATE(HttpStatus.CONFLICT, "현재 상태에서 할 수 없는 요청입니다"),
    DUPLICATE(HttpStatus.CONFLICT, "이미 존재합니다"),
    SHARE_EXPIRED(HttpStatus.GONE, "만료되었거나 취소된 링크입니다"),
    RESUME_ORIGINAL_PURGED(HttpStatus.GONE, "보관 기간이 지나 이력서 원본을 지웠습니다"),
    JOB_POSTING_FETCH_FAILED(HttpStatus.UNPROCESSABLE_CONTENT, "공고 페이지를 읽지 못했습니다"),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "요청 한도를 초과했습니다"),
    LLM_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "AI 응답을 받지 못했습니다"),
    PAYMENT_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "결제 응답이 늦어 처리하지 못했습니다"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "일시적인 오류가 발생했습니다"),
    ;

    val type: String get() = "https://mock-interview/errors/${name.lowercase().replace('_', '-')}"
}

/** 비즈니스 규칙 위반. GlobalExceptionHandler가 Problem Details로 바꾼다. */
open class BusinessException(val code: ErrorCode, override val message: String = code.title) : RuntimeException(message)
