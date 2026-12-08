package com.mockinterview.notification.domain

import com.mockinterview.common.events.NoticeKind
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.jupiter.api.Test

/** REQ-NTF-01 알림 문구와 이동할 주소 */
class NotificationTextTest {

    @Test
    fun `REQ-NTF-01 끝난 작업마다 그 결과 화면으로 가는 주소를 준다`() {
        NotificationText.of(NoticeKind.POSTING_ANALYZED, 7, null).link shouldBe "/job-postings/7"
        NotificationText.of(NoticeKind.RESUME_ANALYSIS_FAILED, 3, null).link shouldBe "/resumes/3"
        NotificationText.of(NoticeKind.REPORT_READY, 12, null).link shouldBe "/interviews/12/report"
        NotificationText.of(NoticeKind.CREDIT_REFUNDED, 12, 1).link shouldBe "/credits"
    }

    @Test
    fun `REQ-NTF-01 이용권 알림은 수량을 말하고, 실패 알림은 다시 하는 방법을 알려 준다`() {
        NotificationText.of(NoticeKind.CREDIT_REFUNDED, null, 1).title shouldBe "이용권 1개를 돌려드렸습니다"
        NotificationText.of(NoticeKind.REPORT_FAILED, 1, null).body shouldBe "리포트 화면에서 다시 평가할 수 있습니다."
    }

    @Test
    fun `REQ-NTF-01 모든 종류에 문구가 있고 문구 규칙(가운뎃점, 긴 대시, 화살표)을 지킨다`() {
        NoticeKind.entries.forEach { kind ->
            val content = NotificationText.of(kind, 1, 2)
            content.link shouldStartWith "/"
            listOf(content.title, content.body).forEach { text ->
                listOf("\u00B7", "\u2014", "\u2192").forEach { text shouldNotContain it }
            }
        }
    }
}
