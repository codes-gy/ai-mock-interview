package com.mockinterview.common.events

import jakarta.validation.constraints.Min
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import org.springframework.validation.annotation.Validated
import java.time.Duration

/** 실시간 표시 정책 값 (Issue #16). application.yml의 app.realtime 한 곳에서 관리한다 */
@Validated
@ConfigurationProperties("app.realtime")
data class RealtimeProperties(
    /** 조각 하나의 글자 수(코드 포인트) */
    @field:Min(1) val chunkSize: Int = 6,
    /** 조각 사이 간격. 0이면 기다리지 않는다(통합 테스트) */
    val chunkInterval: Duration = Duration.ofMillis(40),
)

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(RealtimeProperties::class)
class RealtimeConfig

/** 이름 있는 SSE 이벤트 한 건 */
data class NamedEvent(val name: String, val payload: Any)

/**
 * 면접 스트림에 연결하거나 다시 연결할 때 먼저 보낼 완성본 (REQ-RT-02).
 * 면접 모듈이 연결을 받고, 다른 모듈(평가)은 이 인터페이스로 자기 완성본을 더한다. 소유권 확인은 연결을 받는 쪽이 먼저 한다.
 */
fun interface StreamSnapshotSource {
    fun snapshots(interviewId: Long): List<NamedEvent>
}

/**
 * 저장이 끝난 텍스트를 조각으로 나눠 면접 스트림(키: 면접 ID)으로 보낸다 (REQ-RT-01, Issue #16 방식 B).
 * 검사를 통과해 커밋된 텍스트만 넘겨받으므로 미완성 텍스트는 보내지 않는다 (REQ-RT-03). 작업 실행기 스레드에서 부른다.
 */
@Component
class ChunkedTextSender(
    @Qualifier("interviewStreamHub") private val hub: UserEventHub,
    private val props: RealtimeProperties,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun hasListeners(interviewId: Long): Boolean = hub.connectionCount(interviewId) > 0

    /**
     * [text]를 조각으로 나눠 [event] 이름으로 보낸다. [payload]는 (순서 번호, 조각 수, 조각)으로 보낼 데이터를 만든다.
     * 기다리는 중에 중단되면 false. 남은 조각은 다시 연결할 때 완성본으로 받는다.
     */
    fun send(interviewId: Long, event: String, text: String, payload: (index: Int, total: Int, chunk: String) -> Any): Boolean {
        val chunks = TextChunks.split(text, props.chunkSize)
        chunks.forEachIndexed { i, chunk ->
            hub.sendNamed(interviewId, event, payload(i, chunks.size, chunk))
            if (!pause()) {
                log.debug("조각 전송 중단 interviewId={} event={}", interviewId, event)
                return false
            }
        }
        return true
    }

    private fun pause(): Boolean {
        if (props.chunkInterval.isZero) return true
        return try {
            Thread.sleep(props.chunkInterval.toMillis())
            true
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    /** 이 연결에만 완성본을 보낸다 */
    fun subscribe(interviewId: Long, snapshots: List<NamedEvent>) =
        hub.subscribe(interviewId).also { emitter -> snapshots.forEach { hub.sendTo(interviewId, emitter, it.name, it.payload) } }
}
