package com.mockinterview.admin.infra

import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.math.BigDecimal
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 운영 지표 집계 쿼리 (REQ-ADM-01~03). 여러 모듈의 테이블을 읽기만 하고, 개인 식별 정보(이메일, 사용자 ID, 본문)는 고르지 않는다.
 * 날짜는 [zone]의 자정으로 나눈다.
 */
@Component
class AdminMetricsQueries(private val jdbc: JdbcTemplate) {

    data class DailyCount(val date: LocalDate, val count: Long)
    data class LlmDaily(val date: LocalDate, val model: String?, val calls: Long, val failures: Long, val inputTokens: Long, val outputTokens: Long, val latencyMs: Long)
    data class PromptVersionScore(val promptVersion: String?, val evaluations: Long, val averageScore: BigDecimal)
    data class SourceCount(val source: String, val count: Long)
    data class PurgeRun(val trigger: String, val startedAt: Instant, val finishedAt: Instant, val targetCount: Int, val deletedCount: Int)

    private fun day(column: String, zone: ZoneId) = "CAST(($column AT TIME ZONE '${zone.id}') AS DATE)"

    private fun dailyCount(table: String, column: String, where: String, zone: ZoneId, from: Instant, to: Instant): List<DailyCount> =
        jdbc.query(
            "SELECT ${day(column, zone)} AS d, COUNT(*) AS n FROM $table WHERE $column >= ? AND $column < ? $where GROUP BY d",
            { rs, _ -> DailyCount(rs.getObject("d", LocalDate::class.java), rs.getLong("n")) },
            Timestamp.from(from), Timestamp.from(to),
        )

    fun signups(zone: ZoneId, from: Instant, to: Instant) = dailyCount("users", "created_at", "", zone, from, to)

    fun interviewsStarted(zone: ZoneId, from: Instant, to: Instant) = dailyCount("interviews", "started_at", "", zone, from, to)

    /** 완료: 마지막 질문까지 답해 끝난 면접 (평가 결과와 관계없이) */
    fun interviewsCompleted(zone: ZoneId, from: Instant, to: Instant) =
        dailyCount("interviews", "ended_at", "AND status IN ('COMPLETED', 'EVALUATED', 'EVAL_FAILED')", zone, from, to)

    /** 실패: 질문 생성이 최종 실패한 면접 (시스템 원인) */
    fun interviewsFailed(zone: ZoneId, from: Instant, to: Instant) = dailyCount("interviews", "ended_at", "AND status = 'FAILED'", zone, from, to)

    fun injectionDetections(zone: ZoneId, from: Instant, to: Instant) = dailyCount("injection_events", "created_at", "", zone, from, to)

    fun llmDaily(zone: ZoneId, from: Instant, to: Instant): List<LlmDaily> = jdbc.query(
        """
        SELECT ${day("created_at", zone)} AS d, model, COUNT(*) AS calls, COUNT(*) FILTER (WHERE NOT success) AS failures,
               COALESCE(SUM(input_tokens), 0) AS input_tokens, COALESCE(SUM(output_tokens), 0) AS output_tokens,
               COALESCE(SUM(latency_ms), 0) AS latency_ms
        FROM llm_call_logs WHERE created_at >= ? AND created_at < ?
        GROUP BY d, model
        """.trimIndent(),
        { rs, _ ->
            LlmDaily(
                rs.getObject("d", LocalDate::class.java), rs.getString("model"), rs.getLong("calls"), rs.getLong("failures"),
                rs.getLong("input_tokens"), rs.getLong("output_tokens"), rs.getLong("latency_ms"),
            )
        },
        Timestamp.from(from), Timestamp.from(to),
    )

    /** 실제 LLM(가짜 제외)의 모델별 토큰 합계 (REQ-LLM-08) */
    fun realLlmTokens(from: Instant, to: Instant): List<ModelTokens> = jdbc.query(
        """
        SELECT model, SUM(input_tokens) AS input_tokens, SUM(output_tokens) AS output_tokens
        FROM llm_call_logs WHERE provider <> 'fake' AND created_at >= ? AND created_at < ?
        GROUP BY model
        """.trimIndent(),
        { rs, _ -> ModelTokens(rs.getString("model"), rs.getLong("input_tokens"), rs.getLong("output_tokens")) },
        Timestamp.from(from), Timestamp.from(to),
    )

    data class ModelTokens(val model: String?, val inputTokens: Long, val outputTokens: Long)

    /** 기간 안에 평가가 끝난 면접의 채점 프롬프트 버전별 평균 총점 */
    fun promptVersionScores(from: Instant, to: Instant): List<PromptVersionScore> = jdbc.query(
        """
        SELECT prompt_version, COUNT(*) AS n, ROUND(AVG(total_score), 2) AS avg_score
        FROM evaluations WHERE status = 'EVALUATED' AND evaluated_at >= ? AND evaluated_at < ?
        GROUP BY prompt_version ORDER BY prompt_version NULLS LAST
        """.trimIndent(),
        { rs, _ -> PromptVersionScore(rs.getString("prompt_version"), rs.getLong("n"), rs.getBigDecimal("avg_score")) },
        Timestamp.from(from), Timestamp.from(to),
    )

    fun injectionBySource(from: Instant, to: Instant): List<SourceCount> = jdbc.query(
        "SELECT source, COUNT(*) AS n FROM injection_events WHERE created_at >= ? AND created_at < ? GROUP BY source ORDER BY n DESC, source",
        { rs, _ -> SourceCount(rs.getString("source"), rs.getLong("n")) },
        Timestamp.from(from), Timestamp.from(to),
    )

    fun purgeRuns(from: Instant, to: Instant): List<PurgeRun> = jdbc.query(
        """
        SELECT trigger, started_at, finished_at, target_count, deleted_count FROM purge_runs
        WHERE started_at >= ? AND started_at < ? ORDER BY started_at DESC, id DESC
        """.trimIndent(),
        { rs, _ ->
            PurgeRun(
                rs.getString("trigger"), rs.getTimestamp("started_at").toInstant(), rs.getTimestamp("finished_at").toInstant(),
                rs.getInt("target_count"), rs.getInt("deleted_count"),
            )
        },
        Timestamp.from(from), Timestamp.from(to),
    )
}
