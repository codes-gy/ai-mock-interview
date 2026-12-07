package com.mockinterview.notification.domain

import com.mockinterview.common.events.NoticeKind
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * 사용자 알림 (REQ-NTF-01, 02). 문구는 저장하지 않고 종류와 대상 번호, 수량만 저장해서 읽을 때 만든다([NotificationText]).
 * 개인정보(공고 본문, 이력서 내용)를 담지 않고, 문구를 고치면 지난 알림에도 새 문구가 쓰인다.
 */
@Entity
@Table(name = "notifications")
class Notification(
    @Column(name = "user_id", nullable = false)
    val userId: Long,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 40)
    val kind: NoticeKind,

    @Column(name = "resource_id")
    val resourceId: Long?,

    @Column
    val amount: Int?,

    now: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant = now.truncatedTo(ChronoUnit.MICROS)

    @Column(name = "read_at")
    var readAt: Instant? = null
        protected set

    val isRead: Boolean get() = readAt != null

    fun markRead(now: Instant) {
        if (readAt == null) readAt = now.truncatedTo(ChronoUnit.MICROS)
    }
}

/** 화면에 보일 알림 문구와 누르면 갈 주소 */
data class NotificationContent(val title: String, val body: String, val link: String)

/** 알림 문구 (REQ-NTF-01). 존댓말 평서문으로 무엇이 끝났는지와 다음에 할 일을 쓴다 */
object NotificationText {
    fun of(kind: NoticeKind, resourceId: Long?, amount: Int?): NotificationContent {
        val n = amount ?: 0
        return when (kind) {
            NoticeKind.POSTING_ANALYZED -> NotificationContent("공고 역량 분석이 끝났습니다", "면접에서 확인할 역량과 중요도를 볼 수 있습니다.", "/job-postings/$resourceId")
            NoticeKind.POSTING_ANALYSIS_FAILED -> NotificationContent("공고 역량 분석에 실패했습니다", "공고 화면에서 다시 분석할 수 있습니다.", "/job-postings/$resourceId")
            NoticeKind.RESUME_ANALYZED -> NotificationContent("이력서 경험 추출이 끝났습니다", "뽑은 경험을 확인하고 면접에 쓸 수 있습니다.", "/resumes/$resourceId")
            NoticeKind.RESUME_ANALYSIS_FAILED -> NotificationContent("이력서 경험 추출에 실패했습니다", "이력서 화면에서 다시 분석할 수 있습니다.", "/resumes/$resourceId")
            NoticeKind.REPORT_READY -> NotificationContent("면접 리포트가 나왔습니다", "역량별 점수와 질문별 피드백을 확인해 보세요.", "/interviews/$resourceId/report")
            NoticeKind.REPORT_FAILED -> NotificationContent("면접 평가에 실패했습니다", "리포트 화면에서 다시 평가할 수 있습니다.", "/interviews/$resourceId/report")
            NoticeKind.CREDIT_PURCHASED -> NotificationContent("이용권 ${n}개를 충전했습니다", "이용권 화면에서 내역을 볼 수 있습니다.", CREDITS)
            NoticeKind.CREDIT_REFUNDED -> NotificationContent("이용권 ${n}개를 돌려드렸습니다", "면접을 진행하지 못해 쓴 이용권을 돌려드렸습니다.", CREDITS)
            NoticeKind.CREDIT_GRANTED -> NotificationContent("운영자가 이용권 ${n}개를 지급했습니다", "이용권 화면에서 사유를 볼 수 있습니다.", CREDITS)
            NoticeKind.CREDIT_REVOKED -> NotificationContent("운영자가 이용권 ${n}개를 회수했습니다", "이용권 화면에서 사유를 볼 수 있습니다.", CREDITS)
        }
    }

    private const val CREDITS = "/credits"
}
