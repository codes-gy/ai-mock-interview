package com.mockinterview.llm.infra

import com.mockinterview.llm.application.InjectionEvent
import com.mockinterview.llm.application.InjectionEventRecorder
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp

/**
 * `injection_events`에 기록한다 (REQ-INJ-02, 운영 지표 REQ-ADM-03). 원문은 저장하지 않는다.
 * 호출한 쪽 트랜잭션이 롤백되어도 기록은 남도록 별도 트랜잭션을 쓴다.
 */
class JdbcInjectionEventRecorder(
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : InjectionEventRecorder {

    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    override fun record(events: List<InjectionEvent>) {
        if (events.isEmpty()) return
        try {
            tx.executeWithoutResult {
                jdbc.batchUpdate(
                    "INSERT INTO injection_events (user_id, source, pattern_id, created_at) VALUES (?, ?, ?, ?)",
                    events.map { arrayOf<Any?>(it.userId, it.source, it.patternId, Timestamp.from(it.createdAt)) },
                )
            }
        } catch (e: Exception) {
            log.warn("injection_events 기록 실패 count={}", events.size, e)
        }
    }
}
