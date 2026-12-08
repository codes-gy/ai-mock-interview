package com.mockinterview.privacy

import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.resume.infra.TestPdfs
import com.mockinterview.support.AuthSupport.ACCESS_COOKIE
import com.mockinterview.support.AuthSupport.REFRESH_COOKIE
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.login
import com.mockinterview.support.AuthSupport.setCookieHeader
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper

/** REQ-RET-02 회원 탈퇴, REQ-RET-03 사용자 직접 삭제 */
class WithdrawalIntegrationTest : IntegrationTest() {

    @Autowired lateinit var jsonMapper: JsonMapper

    private fun userId(email: String) = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!

    private fun count(table: String, column: String, id: Long) =
        jdbc.queryForObject("SELECT COUNT(*) FROM $table WHERE $column = ?", Int::class.java, id)!!

    private fun uploadResume(session: Session): Long {
        val response = mockMvc.multipart("/api/resumes") {
            cookie(session.accessCookie)
            // 이력서는 PDF로만 받는다(ADR-016). 글은 그 문장을 담은 한글 PDF로 올린다
            file(MockMultipartFile("file", "resume.pdf", "application/pdf", TestPdfs.korean("이름: 박민수\n연락처 010-2345-6789\n경력: 결제 시스템 개편")))
        }.andReturn().response
        return jsonMapper.readTree(response.contentAsString)["id"].longValue()
    }

    /** 공고 등록, 이력서, 끝난 면접(평가와 리포트 포함), 진행 중이 아닌 상태까지 만든다 */
    private fun userWithData(email: String): Pair<Session, Long> {
        val session = mockMvc.signupSession(email)
        val postingId = mockMvc.registerPosting(session).postingId()
        uploadResume(session)
        val interviewId = jsonMapper.readTree(mockMvc.startInterview(session, postingId, 3).contentAsString)["id"].longValue()
        // 1번은 답하고 나머지는 건너뛰어 면접을 끝낸다 (평가까지 진행)
        mockMvc.answerCurrent(session, interviewId)
        while (!mockMvc.interview(session, interviewId)["currentQuestion"].isNull) mockMvc.answerCurrent(session, interviewId, "")
        // 면접에 쓴 공고를 삭제해 목록에서만 숨긴 상태(soft delete)도 만든다
        mockMvc.delete("/api/job-postings/$postingId") { cookie(session.accessCookie) }
        return session to interviewId
    }

    // ── REQ-RET-02 회원 탈퇴 ─────────────────────────────────────────

    @Test
    fun `REQ-RET-02 탈퇴하면 이력서, 공고, 면접, 답변, 평가, 토큰을 지우고 원장은 익명화해 남긴다`() {
        val (session, interviewId) = userWithData("bye@example.com")
        val id = userId("bye@example.com")
        count("evaluations", "user_id", id) shouldBe 1
        val ledgerBefore = jdbc.queryForObject("SELECT COUNT(*) FROM credit_ledger WHERE user_id = ?", Int::class.java, id)!!

        val response = mockMvc.delete("/api/me") { cookie(session.accessCookie, session.refreshCookie) }.andReturn().response

        response.status shouldBe 204
        response.setCookieHeader(ACCESS_COOKIE) shouldContain "Max-Age=0"
        response.setCookieHeader(REFRESH_COOKIE) shouldContain "Max-Age=0"
        count("users", "id", id) shouldBe 0
        count("resumes", "user_id", id) shouldBe 0
        count("job_postings", "user_id", id) shouldBe 0
        count("interviews", "user_id", id) shouldBe 0
        count("answers", "interview_id", interviewId) shouldBe 0
        count("evaluations", "user_id", id) shouldBe 0
        count("refresh_tokens", "user_id", id) shouldBe 0
        count("credit_wallets", "user_id", id) shouldBe 0
        jdbc.queryForObject("SELECT COUNT(*) FROM resume_originals", Int::class.java) shouldBe 0
        // 원장은 사용자 식별 정보 없이 남는다
        count("credit_ledger", "user_id", id) shouldBe 0
        jdbc.queryForObject("SELECT COUNT(*) FROM credit_ledger WHERE user_id IS NULL", Int::class.java) shouldBe ledgerBefore
    }

    @Test
    fun `REQ-RET-02 탈퇴 후에는 같은 쿠키로 어떤 API도 쓸 수 없고 다시 로그인할 수 없다`() {
        val session = mockMvc.signupSession("gone@example.com")
        mockMvc.delete("/api/me") { cookie(session.accessCookie, session.refreshCookie) }.andReturn().response.status shouldBe 204

        mockMvc.get("/api/me") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 401
        mockMvc.get("/api/resumes") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 401
        mockMvc.get("/api/credits/ledger") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 401
        mockMvc.post("/api/auth/refresh") { cookie(session.refreshCookie) }.andReturn().response.status shouldBe 401
        mockMvc.login("gone@example.com").status shouldBe 401
    }

    @Test
    fun `REQ-RET-02 다른 사용자의 데이터와 이용권 불변식(잔액 = 원장 합계)은 그대로다`() {
        val (leaving, _) = userWithData("leave@example.com")
        val (staying, _) = userWithData("stay@example.com")
        val stayId = userId("stay@example.com")
        val before = jdbc.queryForMap("SELECT (SELECT COUNT(*) FROM interviews WHERE user_id = ?) AS i, (SELECT COUNT(*) FROM resumes WHERE user_id = ?) AS r", stayId, stayId)

        mockMvc.delete("/api/me") { cookie(leaving.accessCookie) }.andReturn().response.status shouldBe 204

        jdbc.queryForMap("SELECT (SELECT COUNT(*) FROM interviews WHERE user_id = ?) AS i, (SELECT COUNT(*) FROM resumes WHERE user_id = ?) AS r", stayId, stayId) shouldBe before
        val wallet = jdbc.queryForObject("SELECT balance FROM credit_wallets WHERE user_id = ?", Int::class.java, stayId)
        wallet shouldBe jdbc.queryForObject("SELECT SUM(amount) FROM credit_ledger WHERE user_id = ?", Int::class.java, stayId)
        mockMvc.get("/api/me") { cookie(staying.accessCookie) }.andReturn().response.status shouldBe 200
    }

    @Test
    fun `REQ-RET-02 데모 계정은 탈퇴할 수 없고 403과 안내를 받는다`() {
        val demo = mockMvc.post("/api/auth/demo").andReturn().response
        val access = jakarta.servlet.http.Cookie(ACCESS_COOKIE, demo.getCookie(ACCESS_COOKIE)!!.value)

        val response = mockMvc.delete("/api/me") { cookie(access) }.andReturn().response

        response.status shouldBe 403
        jsonMapper.readTree(response.contentAsString)["code"].stringValue() shouldBe "FORBIDDEN"
        response.contentAsString shouldContain "데모 계정"
        jdbc.queryForObject("SELECT COUNT(*) FROM users WHERE is_demo", Int::class.java) shouldBe 1 // 데모 계정은 그대로 있다
    }

    // ── REQ-RET-03 사용자 직접 삭제 ──────────────────────────────────

    @Test
    fun `REQ-RET-03 내 데이터 삭제는 이력서, 공고, 면접 기록을 모두 지우고 계정과 이용권은 남긴다`() {
        val (session, _) = userWithData("data@example.com")
        val id = userId("data@example.com")
        val balance = jdbc.queryForObject("SELECT balance FROM credit_wallets WHERE user_id = ?", Int::class.java, id)

        mockMvc.delete("/api/me/data") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        count("resumes", "user_id", id) shouldBe 0
        count("job_postings", "user_id", id) shouldBe 0
        count("interviews", "user_id", id) shouldBe 0
        count("evaluations", "user_id", id) shouldBe 0
        count("users", "id", id) shouldBe 1
        jdbc.queryForObject("SELECT balance FROM credit_wallets WHERE user_id = ?", Int::class.java, id) shouldBe balance
        mockMvc.get("/api/me") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 200
    }

    @Test
    fun `REQ-RET-03 진행 중인 면접이 있으면 데이터 삭제와 그 면접 삭제는 409이고 아무것도 지우지 않는다`() {
        val session = mockMvc.signupSession("busy@example.com")
        val postingId = mockMvc.registerPosting(session).postingId()
        val interviewId = jsonMapper.readTree(mockMvc.startInterview(session, postingId, 3).contentAsString)["id"].longValue()

        mockMvc.delete("/api/me/data") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 409
        mockMvc.delete("/api/interviews/$interviewId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 409

        count("interviews", "id", interviewId) shouldBe 1
        count("job_postings", "id", postingId) shouldBe 1
    }

    @Test
    fun `REQ-RET-03 끝난 면접 기록은 하나씩 지울 수 있고 답변과 평가도 함께 지워진다, 남의 면접은 404`() {
        val (session, interviewId) = userWithData("one@example.com")
        val other = mockMvc.signupSession("other@example.com")

        mockMvc.delete("/api/interviews/$interviewId") { cookie(other.accessCookie) }.andReturn().response.status shouldBe 404
        mockMvc.delete("/api/interviews/$interviewId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 204

        count("interviews", "id", interviewId) shouldBe 0
        count("answers", "interview_id", interviewId) shouldBe 0
        count("evaluations", "interview_id", interviewId) shouldBe 0
        mockMvc.get("/api/interviews/$interviewId") { cookie(session.accessCookie) }.andReturn().response.status shouldBe 404
    }
}
