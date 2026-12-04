package com.mockinterview.interview.application

import com.mockinterview.auth.application.WithdrawalListener
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.interview.infra.InterviewRepository
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

/**
 * 지운 면접의 스트림(`/api/interviews/{id}/stream`) 연결을 끊는다 (Issue #72, REQ-RET-02, 03).
 * 삭제가 커밋된 뒤에만 끊는다. 거부되거나 롤백되면 연결은 그대로다.
 */
@Component
class InterviewStreamCloser(
    @Qualifier("interviewStreamHub") private val hub: UserEventHub,
    private val interviews: InterviewRepository,
) : WithdrawalListener {

    fun closeAfterCommit(interviewIds: Collection<Long>) {
        if (interviewIds.isEmpty()) return
        val close = { interviewIds.forEach(hub::disconnect) }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCommit() = close()
            })
        } else {
            close()
        }
    }

    /** 한 사용자의 모든 면접 스트림. 행을 지우기 전에 ID를 읽어 둔다 */
    fun closeAllOfUserAfterCommit(userId: Long) = closeAfterCommit(interviews.findIdsByUserId(userId))

    override fun beforeWithdraw(userId: Long) = closeAllOfUserAfterCommit(userId)
}
