package com.mockinterview.notification.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.common.events.NoticeKind
import com.mockinterview.common.events.UserEvent
import com.mockinterview.common.events.UserEventHub
import com.mockinterview.common.events.UserNotice
import com.mockinterview.notification.domain.Notification
import com.mockinterview.notification.domain.NotificationText
import com.mockinterview.notification.infra.NotificationRepository
import org.springframework.context.event.EventListener
import org.springframework.data.domain.PageRequest
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant

/** 알림 하나 (REQ-NTF-02) */
data class NotificationView(
    val id: Long,
    val kind: NoticeKind,
    val title: String,
    val body: String,
    /** 누르면 갈 화면 주소 (예: /interviews/3/report) */
    val link: String,
    val createdAt: Instant,
    val read: Boolean,
)

/** 알림 목록. [unreadCount]는 목록에 다 싣지 못한 것까지 센 안 읽은 알림 수 */
data class NotificationList(val unreadCount: Int, val items: List<NotificationView>)

/**
 * 알림 (REQ-NTF-01, 02, 03). 다른 모듈이 발행한 [UserNotice]를 받아 저장하고, 커밋 뒤에 SSE로 `NOTIFICATION` 이벤트를 보낸다.
 * 화면은 이 이벤트를 받으면 목록을 다시 읽어 잠깐 뜨는 알림과 머리말 종의 숫자를 바꾼다.
 */
@Service
class NotificationService(
    private val notifications: NotificationRepository,
    private val events: UserEventHub,
    private val clock: Clock,
) {
    /** 발행한 쪽의 트랜잭션 안에서 저장한다(작업 결과와 함께 저장되거나 함께 취소된다) */
    @EventListener
    @Transactional
    fun on(notice: UserNotice) {
        val saved = notifications.save(Notification(notice.userId, notice.kind, notice.resourceId, notice.amount, clock.instant()))
        events.publish(notice.userId, UserEvent(NOTIFICATION_EVENT, NOTIFICATION_RESOURCE, saved.id, notice.kind.name))
    }

    @Transactional(readOnly = true)
    fun list(user: CurrentUser): NotificationList {
        val items = notifications.findLatest(user.id, PageRequest.of(0, LIST_LIMIT)).map { it.toView() }
        return NotificationList(notifications.countByUserIdAndReadAtIsNull(user.id).toInt(), items)
    }

    /** 내 알림 하나를 읽음으로. 남의 알림이나 없는 알림은 404 */
    @Transactional
    fun markRead(user: CurrentUser, id: Long) {
        val notification = notifications.findByIdOrNull(id)?.takeIf { it.userId == user.id }
            ?: throw BusinessException(ErrorCode.NOT_FOUND, "알림을 찾을 수 없습니다")
        notification.markRead(clock.instant())
    }

    @Transactional
    fun markAllRead(user: CurrentUser) {
        notifications.markAllRead(user.id, clock.instant())
    }

    /** 내 데이터 삭제 (REQ-RET-03). 지운 공고, 이력서, 면접을 가리키는 알림이 남지 않게 함께 지운다 */
    @Transactional
    fun deleteAllFor(user: CurrentUser) {
        notifications.deleteAllByUser(user.id)
    }

    private fun Notification.toView(): NotificationView {
        val content = NotificationText.of(kind, resourceId, amount)
        return NotificationView(id, kind, content.title, content.body, content.link, createdAt, isRead)
    }

    companion object {
        /** 목록에 싣는 최근 알림 수 */
        const val LIST_LIMIT = 30
        const val NOTIFICATION_EVENT = "NOTIFICATION"
        const val NOTIFICATION_RESOURCE = "NOTIFICATION"
    }
}
