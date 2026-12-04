package com.mockinterview.common.events

import org.slf4j.LoggerFactory
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 사용자에게 보내는 SSE 이벤트 (ADR-012). 데이터는 JSON 한 줄이다.
 *
 * ```
 * event:STATUS_CHANGED
 * data:{"type":"STATUS_CHANGED","resourceType":"JOB_POSTING","resourceId":12,"status":"DONE"}
 * ```
 *
 * 화면은 이 이벤트를 받으면 해당 리소스의 조회 API를 다시 부른다. 결과 본문은 이벤트에 싣지 않는다(조회 API가 기준).
 */
data class UserEvent(
    val type: String,
    val resourceType: String,
    val resourceId: Long,
    val status: String,
) {
    companion object {
        const val STATUS_CHANGED = "STATUS_CHANGED"
        const val CONNECTED = "CONNECTED"

        fun statusChanged(resourceType: String, resourceId: Long, status: String) =
            UserEvent(STATUS_CHANGED, resourceType, resourceId, status)
    }
}

/**
 * 사용자별 SSE 연결 관리 (`GET /api/events`). 한 사용자가 여러 탭으로 연결하면 모든 연결에 보낸다.
 *
 * 모듈에서 쓰는 법: `userEventHub.publish(userId, UserEvent.statusChanged("JOB_POSTING", id, "DONE"))`
 * - 트랜잭션 안에서 부르면 커밋된 뒤에 보낸다 (화면이 조회 API로 새 상태를 바로 볼 수 있게).
 * - 연결이 없으면 아무 일도 하지 않는다. 화면은 다시 연결할 때 조회 API로 상태를 맞춘다.
 *
 * 인스턴스 하나(Heroku dyno 1개)의 메모리에만 있다. dyno가 여러 개가 되면 공유 브로커가 필요하다.
 */
class UserEventHub(
    private val jsonMapper: JsonMapper,
    private val timeout: Duration,
    private val emitterFactory: (Duration) -> SseEmitter = { SseEmitter(it.toMillis()) },
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val connections = ConcurrentHashMap<Long, CopyOnWriteArrayList<SseEmitter>>()

    fun subscribe(userId: Long): SseEmitter {
        val emitter = emitterFactory(timeout)
        val list = connections.computeIfAbsent(userId) { CopyOnWriteArrayList() }
        list += emitter
        emitter.onCompletion { remove(userId, emitter) }
        emitter.onTimeout { remove(userId, emitter) }
        emitter.onError { remove(userId, emitter) }
        // 연결 직후 한 번 보내 응답 머리를 내보낸다 (프록시가 첫 바이트를 기다리며 끊지 않게)
        send(userId, emitter, SseEmitter.event().name(UserEvent.CONNECTED).data("{}"))
        return emitter
    }

    fun publish(userId: Long, event: UserEvent) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
                override fun afterCommit() = sendNow(userId, event)
            })
        } else {
            sendNow(userId, event)
        }
    }

    /** 모든 연결에 주석 줄을 보낸다. 끊긴 연결은 이때 정리된다. @return 보낸 연결 수 */
    fun sendHeartbeats(): Int {
        var sent = 0
        connections.forEach { (userId, list) ->
            list.forEach { if (send(userId, it, SseEmitter.event().comment("heartbeat"))) sent++ }
        }
        return sent
    }

    fun connectionCount(userId: Long): Int = connections[userId]?.size ?: 0

    /** 한 사용자의 연결을 모두 닫는다 (탈퇴, REQ-RET-02). 이후 이벤트는 그 사용자에게 가지 않는다 */
    fun disconnect(userId: Long) {
        connections.remove(userId)?.forEach { runCatching { it.complete() } }
    }

    /** [key]의 모든 연결에 이름 있는 이벤트를 바로 보낸다 (면접 질문 조각 등). 연결이 없으면 아무것도 하지 않는다 */
    fun sendNamed(key: Long, name: String, payload: Any) {
        val list = connections[key] ?: return
        val data = jsonMapper.writeValueAsString(payload)
        list.forEach { send(key, it, SseEmitter.event().name(name).data(data)) }
    }

    /** 연결 하나에만 보낸다 (재연결한 쪽에 완성본을 다시 보낼 때) */
    fun sendTo(key: Long, emitter: SseEmitter, name: String, payload: Any): Boolean =
        send(key, emitter, SseEmitter.event().name(name).data(jsonMapper.writeValueAsString(payload)))

    /** 모든 연결을 닫는다. 종료 시와 테스트 정리에 쓴다. */
    fun closeAll() {
        connections.values.flatten().forEach { runCatching { it.complete() } }
        connections.clear()
    }

    private fun sendNow(userId: Long, event: UserEvent) {
        val list = connections[userId] ?: return
        val data = jsonMapper.writeValueAsString(event)
        list.forEach { send(userId, it, SseEmitter.event().name(event.type).data(data)) }
    }

    private fun send(userId: Long, emitter: SseEmitter, event: SseEmitter.SseEventBuilder): Boolean =
        try {
            emitter.send(event)
            true
        } catch (e: Exception) {
            log.debug("SSE 전송 실패, 연결 정리 userId={}", userId, e)
            remove(userId, emitter)
            runCatching { emitter.completeWithError(e) }
            false
        }

    private fun remove(userId: Long, emitter: SseEmitter) {
        connections.computeIfPresent(userId) { _, list ->
            list.remove(emitter)
            list.ifEmpty { null }
        }
    }
}
