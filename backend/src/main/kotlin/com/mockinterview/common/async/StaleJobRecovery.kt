package com.mockinterview.common.async

import org.slf4j.LoggerFactory
import java.time.Clock
import java.time.Instant

/**
 * 오래 멈춘 작업 복구에 참여하는 모듈이 구현한다 (ADR-012 5단계). 빈으로 등록하면 [StaleJobRecovery]가 자동으로 부른다.
 *
 * 구현 규칙:
 * - `PENDING`이면서 작업 요청 시각이 [staleBefore]보다 이전인 작업만 `FAILED`로 바꾼다 (같은 시각은 유지).
 * - 상태 변경은 조건부 UPDATE(`WHERE status = 'PENDING' AND requested_at < :staleBefore`)로 해서 멱등하게 만든다.
 *   두 번 실행하거나 정상 완료와 겹쳐도 한 번만 바뀐다.
 * - 보상(이용권 환불 등)이 필요하면 상태 변경과 같은 트랜잭션에서 하고, 보상도 멱등 키로 중복을 막는다.
 * - 바뀐 작업마다 [com.mockinterview.common.events.UserEventHub]로 `FAILED` 이벤트를 보낸다.
 *
 * @return 이번에 FAILED로 바꾼 작업 수
 */
interface StaleJobHandler {
    /** 로그와 결과에 쓰는 이름. 예: `job-posting-analysis` */
    val name: String

    fun failStaleJobs(staleBefore: Instant): Int
}

/**
 * 등록된 모든 [StaleJobHandler]를 돌린다. 시작 시와 `app.async.stale-check-interval`마다 실행된다(AsyncConfig).
 * 테스트는 이 빈을 주입받아 [recoverStaleJobs]를 직접 부른다.
 */
class StaleJobRecovery(
    private val handlers: List<StaleJobHandler>,
    private val properties: AsyncProperties,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** @return 모듈 이름별로 이번에 FAILED로 바꾼 수. 실패한 모듈은 빠진다 */
    fun recoverStaleJobs(): Map<String, Int> {
        val staleBefore = clock.instant().minus(properties.staleAfter)
        val result = linkedMapOf<String, Int>()
        for (handler in handlers) {
            try {
                val count = handler.failStaleJobs(staleBefore)
                result[handler.name] = count
                if (count > 0) log.warn("오래 멈춘 작업을 FAILED로 바꿈 handler={} count={}", handler.name, count)
            } catch (e: Exception) {
                log.error("오래 멈춘 작업 복구 실패 handler={}", handler.name, e)
            }
        }
        return result
    }
}
