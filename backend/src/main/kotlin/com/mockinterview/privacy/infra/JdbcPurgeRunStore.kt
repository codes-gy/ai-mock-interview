package com.mockinterview.privacy.infra

import com.mockinterview.privacy.application.PurgeRunReader
import com.mockinterview.privacy.application.PurgeRunRecorder
import com.mockinterview.privacy.application.PurgeRunView
import com.mockinterview.privacy.application.PurgeTrigger
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.sql.Timestamp
import java.time.Instant

/** `purge_runs` 기록과 조회 (REQ-RET-04). 호출한 쪽 트랜잭션과 무관하게 바로 남긴다(자동 커밋) */
@Component
class JdbcPurgeRunStore(private val jdbc: JdbcTemplate) : PurgeRunRecorder, PurgeRunReader {

    override fun record(trigger: PurgeTrigger, startedAt: Instant, finishedAt: Instant, targetCount: Int, deletedCount: Int): Long =
        requireNotNull(
            jdbc.queryForObject(
                """
                INSERT INTO purge_runs (trigger, started_at, finished_at, target_count, deleted_count)
                VALUES (?, ?, ?, ?, ?) RETURNING id
                """.trimIndent(),
                Long::class.java,
                trigger.name, Timestamp.from(startedAt), Timestamp.from(finishedAt), targetCount, deletedCount,
            ),
        )

    override fun recent(limit: Int): List<PurgeRunView> = jdbc.query(
        "SELECT id, trigger, started_at, finished_at, target_count, deleted_count FROM purge_runs ORDER BY started_at DESC, id DESC LIMIT ?",
        { rs, _ ->
            PurgeRunView(
                id = rs.getLong("id"),
                trigger = PurgeTrigger.valueOf(rs.getString("trigger")),
                startedAt = rs.getTimestamp("started_at").toInstant(),
                finishedAt = rs.getTimestamp("finished_at").toInstant(),
                targetCount = rs.getInt("target_count"),
                deletedCount = rs.getInt("deleted_count"),
            )
        },
        limit,
    )
}
