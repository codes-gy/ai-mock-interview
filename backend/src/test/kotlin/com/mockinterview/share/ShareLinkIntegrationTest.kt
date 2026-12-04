package com.mockinterview.share

import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.interview.InterviewSupport.submitAnswer
import com.mockinterview.share.application.ShareLinkService
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.login
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import java.time.Duration
import java.time.Instant

/** 리포트 공유 링크 (기획서 6.13절 REQ-SHR-01~04) */
class ShareLinkIntegrationTest : IntegrationTest() {

    @Autowired lateinit var shareLinks: ShareLinkService

    private val phone = "010-1234-5678"

    /** 가입, 면접, 평가까지 끝난 면접. 1번 답변에 전화번호를 넣어 마스킹을 확인할 수 있게 한다 */
    private fun evaluated(email: String = "user@example.com"): Pair<Session, Long> {
        val (session, _, id) = mockMvc.startedInterview(email, questionCount = 3)
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()
        mockMvc.submitAnswer(session, id, q1, text = "연락처는 $phone 입니다. 당시 캐시를 도입해 응답 시간을 40% 줄였습니다.")
        mockMvc.finishInterview(session, id)
        return session to id
    }

    private fun create(session: Session, id: Long, days: Int? = null): MockHttpServletResponse =
        mockMvc.post("/api/interviews/$id/share-links") {
            cookie(session.accessCookie)
            contentType = MediaType.APPLICATION_JSON
            content = if (days == null) "{}" else """{"expiresInDays":$days}"""
        }.andReturn().response

    /** 로그인 쿠키 없이 연다 */
    private fun open(token: String): MockHttpServletResponse = mockMvc.get("/api/public/reports/$token").andReturn().response

    private fun links(session: Session, id: Long) =
        mockMvc.get("/api/interviews/$id/share-links") { cookie(session.accessCookie) }.andReturn().response.json()

    private fun relogin(email: String = "user@example.com") = mockMvc.login(email).session()

    // ───────────── REQ-SHR-01 만들기 ─────────────

    @Test
    fun `REQ-SHR-01 기간을 고르지 않으면 7일짜리 링크를 만들고 토큰 원문은 응답에만 있고 DB에는 해시만 있다`() {
        val (session, id) = evaluated()

        val response = create(session, id)

        response.status shouldBe 201
        val body = response.json()
        val token = body["token"].stringValue()
        token.length shouldBe 43
        body["path"].stringValue() shouldBe "/share/$token"
        body["link"]["expiresAt"].stringValue() shouldBe DEFAULT_NOW.plus(Duration.ofDays(7)).toString()
        body["link"]["state"].stringValue() shouldBe "ACTIVE"
        val stored = jdbc.queryForObject("SELECT token_hash FROM share_links", String::class.java)!!
        stored shouldNotBe token
        stored.length shouldBe 64
        jdbc.queryForObject("SELECT COUNT(*) FROM share_links WHERE token_hash LIKE ?", Int::class.java, "%$token%") shouldBe 0
    }

    @Test
    fun `REQ-SHR-01 기간은 1, 7, 30일만 고를 수 있고 그 외는 400`() {
        val (session, id) = evaluated()

        listOf(1, 7, 30).forEach { days ->
            create(session, id, days).json()["link"]["expiresAt"].stringValue() shouldBe DEFAULT_NOW.plus(Duration.ofDays(days.toLong())).toString()
        }
        listOf(0, 2, 31).forEach { create(session, id, it).status shouldBe 400 }
        jdbc.queryForObject("SELECT COUNT(*) FROM share_links", Int::class.java) shouldBe 3
    }

    @Test
    fun `REQ-SHR-01 평가가 끝나지 않은 면접은 공유할 수 없고(409) 남의 면접은 404`() {
        val (session, _, inProgress) = mockMvc.startedInterview(questionCount = 3)
        create(session, inProgress).status shouldBe 409

        val (_, ownerInterview) = evaluated("owner@example.com")
        create(session, ownerInterview).status shouldBe 404
        jdbc.queryForObject("SELECT COUNT(*) FROM share_links", Int::class.java) shouldBe 0
    }

    // ───────────── REQ-SHR-02 비로그인 열람 ─────────────

    @Test
    fun `REQ-SHR-02 로그인하지 않아도 링크로 마스킹된 리포트를 본다`() {
        val (session, id) = evaluated()
        val token = create(session, id).json()["token"].stringValue()

        val response = open(token)

        response.status shouldBe 200
        val body = response.json()
        body["grade"].isNull shouldBe false
        body["questions"].size() shouldBe 3
        body["competencyScores"].size() shouldBe 3
        body["answerMetrics"]["answerCount"].intValue() shouldBe 9 // 본 질문 3개와 꼬리 질문 6개
        response.contentAsString shouldNotContain phone
        body["questions"][0]["answer"].stringValue() shouldContain "캐시를 도입해"
    }

    @Test
    fun `REQ-SHR-02 공유 리포트에는 회원, 면접 ID, 재평가, 이력서, 이용권 정보와 다른 면접이 없다`() {
        val (session, first) = evaluated()
        val firstToken = create(session, first).json()["token"].stringValue()
        // 같은 사용자의 다른 면접 (다른 답변)
        val postingId = jdbc.queryForObject("SELECT job_posting_id FROM interviews WHERE id = ?", Long::class.java, first)!!
        val second = com.mockinterview.interview.InterviewSupport.run { mockMvc.startInterview(session, postingId, 3).json()["id"].longValue() }
        val q1 = mockMvc.interview(session, second)["currentQuestion"]["id"].longValue()
        mockMvc.submitAnswer(session, second, q1, text = "두 번째 면접에서만 쓴 답변 ZZ-SECOND 입니다.")

        val response = open(firstToken)

        val keys = response.json().propertyNames().asSequence().toSet()
        keys shouldBe setOf(
            "totalScore", "grade", "competencyScores", "strengths", "weaknesses", "questions", "answerMetrics", "evaluatedAt", "expiresAt",
        )
        response.contentAsString shouldNotContain "user@example.com"
        response.contentAsString shouldNotContain "ZZ-SECOND"
        response.contentAsString shouldNotContain "\"interviewId\""
        response.contentAsString shouldNotContain "balance"
        response.contentAsString shouldNotContain "resume"
    }

    // ───────────── REQ-SHR-03 만료, 취소, 없음 ─────────────

    @Test
    fun `REQ-SHR-03 만료 시각 직전까지는 열리고 정각부터는 410 SHARE_EXPIRED`() {
        val (session, id) = evaluated()
        val token = create(session, id, 1).json()["token"].stringValue()

        clock.setTo(DEFAULT_NOW.plus(Duration.ofDays(1)).minusMillis(1))
        open(token).status shouldBe 200

        clock.setTo(DEFAULT_NOW.plus(Duration.ofDays(1)))
        val expired = open(token)
        expired.status shouldBe 410
        expired.json()["code"].stringValue() shouldBe "SHARE_EXPIRED"
        links(relogin(), id)[0]["state"].stringValue() shouldBe "EXPIRED"
    }

    @Test
    fun `REQ-SHR-03 취소한 링크는 410이고 다른 링크는 그대로 열린다`() {
        val (session, id) = evaluated()
        val first = create(session, id).json()
        val second = create(session, id).json()

        val revoked = mockMvc.delete("/api/share-links/${first["link"]["id"].longValue()}") { cookie(session.accessCookie) }.andReturn().response
        revoked.status shouldBe 200
        revoked.json()["state"].stringValue() shouldBe "REVOKED"

        open(first["token"].stringValue()).status shouldBe 410
        open(second["token"].stringValue()).status shouldBe 200
    }

    @Test
    fun `REQ-SHR-03 REQ-AUTH-03 남의 링크는 취소할 수 없다 (404)`() {
        val (session, id) = evaluated("owner@example.com")
        val link = create(session, id).json()
        val other = mockMvc.signupSession("other@example.com")

        mockMvc.delete("/api/share-links/${link["link"]["id"].longValue()}") { cookie(other.accessCookie) }.andReturn().response.status shouldBe 404
        open(link["token"].stringValue()).status shouldBe 200
    }

    @Test
    fun `REQ-SHR-03 없는 토큰과 형식이 틀린 토큰은 404`() {
        open("a".repeat(43)).status shouldBe 404
        open("short").status shouldBe 404
        open("a".repeat(43)).json()["code"].stringValue() shouldBe "NOT_FOUND"
    }

    @Test
    fun `REQ-SHR-03 면접 기록이나 회원을 지우면 링크도 더 열리지 않는다 (404)`() {
        val (session, id) = evaluated()
        val token = create(session, id).json()["token"].stringValue()
        jdbc.update("DELETE FROM interviews WHERE id = ?", id)
        open(token).status shouldBe 404

        val (session2, id2) = evaluated("second@example.com")
        val token2 = create(session2, id2).json()["token"].stringValue()
        jdbc.update("DELETE FROM users WHERE email = 'second@example.com'")
        open(token2).status shouldBe 404
    }

    @Test
    fun `REQ-SHR-03 REQ-RET-02 REQ-RET-03 면접 기록 삭제, 내 데이터 전체 삭제, 회원 탈퇴 API를 거치면 링크가 더 열리지 않는다`() {
        val (s1, id1) = evaluated("one@example.com")
        val t1 = create(s1, id1).json()["token"].stringValue()
        mockMvc.delete("/api/interviews/$id1") { cookie(s1.accessCookie) }.andReturn().response.status shouldBe 204
        open(t1).status shouldBe 404

        val (s2, id2) = evaluated("two@example.com")
        val t2 = create(s2, id2).json()["token"].stringValue()
        mockMvc.delete("/api/me/data") { cookie(s2.accessCookie) }.andReturn().response.status shouldBe 204
        open(t2).status shouldBe 404

        val (s3, id3) = evaluated("three@example.com")
        val t3 = create(s3, id3).json()["token"].stringValue()
        mockMvc.delete("/api/me") { cookie(s3.accessCookie, s3.refreshCookie) }.andReturn().response.status shouldBe 204
        open(t3).status shouldBe 404
        jdbc.queryForObject("SELECT COUNT(*) FROM share_links", Int::class.java) shouldBe 0
    }

    @Test
    fun `REQ-SHR-03 지우지 않고 무효로 만드는 경로(탈퇴, 기록 삭제)는 링크를 모두 취소한다`() {
        val (session, id) = evaluated()
        val a = create(session, id).json()["token"].stringValue()
        val b = create(session, id).json()["token"].stringValue()
        val userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'user@example.com'", Long::class.java)!!

        shareLinks.revokeAllForUser(userId) shouldBe 2
        shareLinks.revokeAllForUser(userId) shouldBe 0
        shareLinks.revokeAllForInterview(id) shouldBe 0

        open(a).status shouldBe 410
        open(b).status shouldBe 410
    }

    // ───────────── REQ-SHR-04 열람 기록 ─────────────

    @Test
    fun `REQ-SHR-04 열 때마다 열람 횟수와 마지막 열람 시각을 남기고 작성자 목록에 보여 준다`() {
        val (session, id) = evaluated()
        val token = create(session, id).json()["token"].stringValue()
        links(session, id)[0]["viewCount"].intValue() shouldBe 0

        open(token)
        clock.advance(Duration.ofMinutes(3))
        open(token)

        val link = links(relogin(), id)[0]
        link["viewCount"].intValue() shouldBe 2
        Instant.parse(link["lastViewedAt"].stringValue()) shouldBe DEFAULT_NOW.plus(Duration.ofMinutes(3))
    }

    @Test
    fun `REQ-SHR-04 만료나 취소로 열리지 않은 요청은 열람으로 세지 않는다`() {
        val (session, id) = evaluated()
        val created = create(session, id).json()
        mockMvc.delete("/api/share-links/${created["link"]["id"].longValue()}") { cookie(session.accessCookie) }

        open(created["token"].stringValue()).status shouldBe 410

        jdbc.queryForObject("SELECT view_count FROM share_links", Int::class.java) shouldBe 0
    }
}
