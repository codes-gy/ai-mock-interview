package com.mockinterview.common.events

/** 사용자에게 알릴 일의 종류 (REQ-NTF-01). 문구와 이동할 주소는 알림 모듈이 정한다 */
enum class NoticeKind {
    POSTING_ANALYZED,
    POSTING_ANALYSIS_FAILED,
    RESUME_ANALYZED,
    RESUME_ANALYSIS_FAILED,
    REPORT_READY,
    REPORT_FAILED,
    CREDIT_PURCHASED,
    CREDIT_REFUNDED,
    CREDIT_GRANTED,
    CREDIT_REVOKED,
}

/**
 * 사용자에게 알릴 일이 생겼다 (REQ-NTF-01). 모듈은 Spring 이벤트로 발행하고 알림 모듈이 받아 저장한다.
 * 모듈끼리 직접 참조하지 않으려고 common에 둔다(가입 이벤트 UserRegistered와 같은 방식).
 * 작업 결과를 바꾸는 트랜잭션 안에서 발행하므로 결과와 알림이 함께 저장되거나 함께 취소된다.
 *
 * @param resourceId 알림을 누르면 갈 대상(공고, 이력서, 면접)의 번호. 이용권 알림은 null
 * @param amount 이용권 수량(양수). 이용권 알림에만 쓴다
 */
data class UserNotice(val userId: Long, val kind: NoticeKind, val resourceId: Long? = null, val amount: Int? = null)
