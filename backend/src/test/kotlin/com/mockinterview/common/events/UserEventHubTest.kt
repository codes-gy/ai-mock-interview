package com.mockinterview.common.events

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionSynchronizationUtils
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import tools.jackson.databind.json.JsonMapper
import java.io.IOException
import java.time.Duration

class UserEventHubTest {

    /** 실제 응답 대신 보낸 내용을 모아 두는 SseEmitter */
    class RecordingEmitter(private val failing: Boolean = false) : SseEmitter() {
        val sent = mutableListOf<String>()
        override fun send(builder: SseEventBuilder) {
            if (failing) throw IOException("연결 끊김")
            sent += builder.build().joinToString("") { it.data.toString() }
        }
    }

    private val created = mutableListOf<RecordingEmitter>()
    private var nextFailing = false
    private val hub = UserEventHub(JsonMapper.builder().build(), Duration.ofMinutes(30)) {
        RecordingEmitter(nextFailing).also { created += it }
    }

    @AfterEach
    fun clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization()
    }

    private val event = UserEvent.statusChanged("JOB_POSTING", 7, "DONE")

    @Test
    fun `TECH 이벤트는 해당 사용자의 모든 연결에 전달되고 다른 사용자에게는 가지 않는다`() {
        hub.subscribe(1)
        hub.subscribe(1) // 같은 사용자의 두 번째 탭
        hub.subscribe(2)
        val (tab1, tab2, other) = created
        listOf(tab1, tab2, other).forEach { it.sent.clear() } // 연결 직후 보내는 connected 이벤트 제외

        hub.publish(1, event)

        tab1.sent shouldHaveSize 1
        tab2.sent shouldHaveSize 1
        other.sent.shouldBeEmpty()
        tab1.sent.single() shouldContain "event:STATUS_CHANGED"
        tab1.sent.single() shouldContain """"resourceType":"JOB_POSTING""""
        tab1.sent.single() shouldContain """"resourceId":7"""
        tab1.sent.single() shouldContain """"status":"DONE""""
    }

    @Test
    fun `TECH 연결하면 바로 connected 이벤트를 보내 프록시 버퍼링 없이 스트림이 열리게 한다`() {
        hub.subscribe(1)
        created.single().sent.single() shouldContain "event:CONNECTED"
    }

    @Test
    fun `TECH 트랜잭션 안에서 발행한 이벤트는 커밋된 뒤에 보낸다`() {
        hub.subscribe(1)
        val emitter = created.single().also { it.sent.clear() }
        TransactionSynchronizationManager.initSynchronization()

        hub.publish(1, event)
        emitter.sent.shouldBeEmpty()

        TransactionSynchronizationUtils.invokeAfterCommit(TransactionSynchronizationManager.getSynchronizations())
        emitter.sent shouldHaveSize 1
    }

    @Test
    fun `TECH heartbeat는 모든 연결에 주석 줄을 보낸다`() {
        hub.subscribe(1)
        hub.subscribe(2)
        created.forEach { it.sent.clear() }

        hub.sendHeartbeats() shouldBe 2

        created.forEach { it.sent.single() shouldContain ":heartbeat" }
    }

    @Test
    fun `TECH 보내기에 실패한 연결은 목록에서 빠진다`() {
        hub.subscribe(1)
        nextFailing = true
        runCatching { hub.subscribe(1) } // connected 전송이 실패해도 예외를 밖으로 던지지 않는다
        hub.connectionCount(1) shouldBe 1

        hub.publish(1, event)
        hub.sendHeartbeats() shouldBe 1
    }

    @Test
    fun `TECH 연결이 없는 사용자에게 발행해도 오류가 나지 않는다`() {
        hub.publish(99, event)
        hub.connectionCount(99) shouldBe 0
    }
}
