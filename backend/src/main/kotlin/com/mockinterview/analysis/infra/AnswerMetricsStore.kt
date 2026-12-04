package com.mockinterview.analysis.infra

import com.mockinterview.analysis.domain.AnswerMetrics
import com.mockinterview.analysis.domain.LengthStatus
import com.mockinterview.analysis.domain.StarElement
import com.mockinterview.analysis.domain.StarResult
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper
import java.sql.Timestamp
import java.time.Instant

/** answer_metrics 읽기와 쓰기. 지표는 답변당 한 행이고 다시 계산해도 같으므로 이미 있으면 그대로 둔다 */
@Component
class AnswerMetricsStore(private val jdbc: JdbcTemplate, private val json: JsonMapper) {

    fun insertIfAbsent(answerId: Long, m: AnswerMetrics, now: Instant): Boolean =
        jdbc.update(
            """
            INSERT INTO answer_metrics (answer_id, char_count, sentence_count, avg_sentence_length, length_status,
                                        filler_counts, star, numeric_count, created_at)
            VALUES (?, ?, ?, ?, ?, CAST(? AS JSONB), CAST(? AS JSONB), ?, ?)
            ON CONFLICT (answer_id) DO NOTHING
            """.trimIndent(),
            answerId, m.charCount, m.sentenceCount, m.averageSentenceLength, m.lengthStatus.name,
            json.writeValueAsString(m.fillerCounts),
            json.writeValueAsString(mapOf("present" to m.star.present.map { it.name }, "missing" to m.star.missing.map { it.name })),
            m.quantitativeCount, Timestamp.from(now),
        ) == 1

    fun findByAnswerIds(answerIds: Collection<Long>): Map<Long, AnswerMetrics> {
        if (answerIds.isEmpty()) return emptyMap()
        val placeholders = answerIds.joinToString(",") { "?" }
        return jdbc.query(
            """
            SELECT answer_id, char_count, sentence_count, avg_sentence_length, length_status,
                   filler_counts::text AS fillers, star::text AS star, numeric_count
            FROM answer_metrics WHERE answer_id IN ($placeholders)
            """.trimIndent(),
            { rs, _ ->
                val fillerNode = json.readTree(rs.getString("fillers"))
                val starNode = json.readTree(rs.getString("star"))
                fun elements(field: String) = starNode.get(field).let { a -> (0 until a.size()).map { StarElement.valueOf(a.get(it).stringValue()) } }
                rs.getLong("answer_id") to AnswerMetrics(
                    charCount = rs.getInt("char_count"),
                    sentenceCount = rs.getInt("sentence_count"),
                    averageSentenceLength = rs.getBigDecimal("avg_sentence_length"),
                    lengthStatus = LengthStatus.valueOf(rs.getString("length_status")),
                    // 저장한 순서와 상관없이 습관어 목록 순서로 돌려준다 (다시 계산한 값과 같게)
                    fillerCounts = com.mockinterview.analysis.domain.AnswerAnalyzer.FILLERS
                        .mapNotNull { f -> fillerNode.get(f)?.intValue()?.let { f to it } }.toMap(),
                    star = StarResult(elements("present"), elements("missing")),
                    quantitativeCount = rs.getInt("numeric_count"),
                )
            },
            *answerIds.toTypedArray(),
        ).toMap()
    }
}
