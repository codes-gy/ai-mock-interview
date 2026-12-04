package com.mockinterview.auth.application

import com.mockinterview.auth.infra.UserRepository
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.common.error.ErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 탈퇴하지 않은 사용자인가. 인증 필터가 요청마다 묻는다 (토큰이 유효해도 탈퇴했으면 인증하지 않는다) */
fun interface ActiveUserChecker {
    fun isActive(userId: Long): Boolean
}

/**
 * 탈퇴 직전에 다른 모듈이 할 일 (Issue #72). 사용자 행을 지우기 전, 같은 트랜잭션 안에서 부른다.
 * 인증 모듈이 다른 모듈을 몰라도 되도록 다른 모듈(면접 스트림 끊기 등)이 구현한다.
 */
fun interface WithdrawalListener {
    fun beforeWithdraw(userId: Long)
}

/**
 * 회원 탈퇴 (REQ-RET-02). 사용자 행을 지우면 외래 키(ON DELETE CASCADE)로 이력서와 원본, 공고(목록에서 숨긴 것 포함), 면접,
 * 질문, 답변, 평가, 리포트, 지갑, 리프레시 토큰이 한 문장 안에서 함께 지워진다. 이용권 원장, 결제 기록, 인젝션 탐지 기록은
 * 사용자 열만 NULL이 되어(ON DELETE SET NULL) 식별 정보 없이 남는다.
 */
@Service
class AccountService(
    private val users: UserRepository,
    private val events: UserEventHub,
    private val listeners: List<WithdrawalListener>,
) {

    @Transactional
    fun withdraw(user: CurrentUser) {
        if (user.isDemo) {
            throw BusinessException(ErrorCode.FORBIDDEN, "데모 계정은 여러 사람이 함께 쓰는 공용 계정이라 탈퇴할 수 없습니다")
        }
        listeners.forEach { it.beforeWithdraw(user.id) }
        users.deleteHard(user.id)
        events.disconnect(user.id) // 열린 SSE 연결도 끊는다 (Issue #67)
    }
}
