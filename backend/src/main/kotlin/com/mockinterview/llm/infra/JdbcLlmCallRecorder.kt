package com.mockinterview.llm.infra

import com.mockinterview.llm.application.LlmCallRecord
import com.mockinterview.llm.application.LlmCallRecorder
import org.slf4j.LoggerFactory
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.sql.Timestamp

/**
 * `llm_call_logs`에 한 행씩 기록한다 (REQ-LLM-05). 본문은 저장하지 않는다.
 * 호출한 쪽 트랜잭션이 롤백되어도(예: 질문 생성 실패로 면접 FAILED) 기록은 남도록 별도 트랜잭션을 쓴다.
 */
class JdbcLlmCallRecorder(
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : LlmCallRecorder {

    private val log = LoggerFactory.getLogger(javaClass)
    private val tx = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    override fun record(record: LlmCallRecord) {
        try {
            tx.executeWithoutResult {
                jdbc.update(
                    """
                    INSERT INTO llm_call_logs
                      (task, prompt_version, provider, model, input_tokens, output_tokens, latency_ms, success, error_type, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """.trimIndent(),
                    record.task.name,
                    record.promptVersion,
                    record.provider,
                    record.model,
                    record.inputTokens,
                    record.outputTokens,
                    record.latencyMs,
                    record.success,
                    record.errorType?.name,
                    Timestamp.from(record.createdAt),
                )
            }
        } catch (e: Exception) {
            log.warn("llm_call_logs 기록 실패 task={}", record.task, e)
        }
    }
}
