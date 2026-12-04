package com.mockinterview.privacy.application

import com.mockinterview.privacy.domain.RetentionPolicy
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/** 이력서 원본 한 건 (파기 후보) */
data class OriginalRef(val resumeId: Long, val uploadedAt: Instant)

/**
 * 이력서 원본 저장소 포트. 이력서 모듈(resume.infra)이 구현한다. 이 모듈은 이력서 모듈에 의존하지 않는다.
 */
interface ResumeOriginalStore {
    /** [cutoff] 이전(같은 시각 포함)에 올린, 아직 남은 원본 */
    fun findUploadedAtOrBefore(cutoff: Instant): List<OriginalRef>

    /** 원본을 지우고 이력서에 파기 시각을 남긴다. 이번 호출이 지웠으면 true(이미 지워졌으면 false). 호출마다 별도 트랜잭션 */
    fun purge(resumeId: Long, now: Instant): Boolean
}

enum class PurgeTrigger { SCHEDULED, MANUAL }

data class PurgeRunView(
    val id: Long,
    val trigger: PurgeTrigger,
    val startedAt: Instant,
    val finishedAt: Instant,
    /** 이번 실행이 보관 기한이 지났다고 판단한 원본 수 */
    val targetCount: Int,
    /** 이번 실행이 실제로 지운 원본 수 (동시에 돈 다른 실행이 먼저 지운 것은 빠진다) */
    val deletedCount: Int,
)

fun interface PurgeRunRecorder {
    fun record(trigger: PurgeTrigger, startedAt: Instant, finishedAt: Instant, targetCount: Int, deletedCount: Int): Long
}

fun interface PurgeRunReader {
    fun recent(limit: Int): List<PurgeRunView>
}

/**
 * 이력서 원본 파기 작업 (REQ-RET-01, 04). 주기 실행([RetentionScheduler])과 운영자 수동 실행이 같은 메서드를 부른다.
 *
 * 멱등: 원본마다 조건부 삭제라 여러 번, 동시에 실행해도 한 번만 지워진다. 실행마다 대상 건수와 삭제 건수를 `purge_runs`에 남긴다.
 */
@Service
class PurgeService(
    private val originals: ResumeOriginalStore,
    private val recorder: PurgeRunRecorder,
    private val reader: PurgeRunReader,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun purgeExpiredOriginals(trigger: PurgeTrigger): PurgeRunView {
        val startedAt = clock.instant()
        val targets = originals.findUploadedAtOrBefore(RetentionPolicy.candidateCutoff(startedAt))
            .filter { RetentionPolicy.isOriginalExpired(it.uploadedAt, startedAt) }
        val deleted = targets.count { originals.purge(it.resumeId, startedAt) }
        val finishedAt = clock.instant()
        val id = recorder.record(trigger, startedAt, finishedAt, targets.size, deleted)
        if (targets.isNotEmpty()) log.info("이력서 원본 파기 trigger={} 대상={} 삭제={}", trigger, targets.size, deleted)
        return PurgeRunView(id, trigger, startedAt, finishedAt, targets.size, deleted)
    }

    fun recentRuns(limit: Int = 20): List<PurgeRunView> = reader.recent(limit)
}

/**
 * 파기 작업 주기 실행 (기본 1시간, `app.retention.purge-interval`). `app.async.scheduling-enabled=false`(통합 테스트)면 만들지 않는다.
 * 테스트는 [PurgeService.purgeExpiredOriginals]를 직접 부른다.
 */
@Component
@ConditionalOnProperty("app.async.scheduling-enabled", havingValue = "true", matchIfMissing = true)
class RetentionScheduler(private val purge: PurgeService) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Scheduled(fixedDelayString = "\${app.retention.purge-interval:1h}", initialDelayString = "\${app.retention.purge-initial-delay:1m}")
    fun run() {
        try {
            purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED)
        } catch (e: Exception) {
            log.error("이력서 원본 파기 작업 실패 (다음 주기에 다시 실행)", e)
        }
    }
}
