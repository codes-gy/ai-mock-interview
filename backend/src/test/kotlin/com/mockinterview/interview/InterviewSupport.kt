package com.mockinterview.interview

import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.signupSession
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.util.UUID

/** 면접 통합 테스트 도구. 답변 문장은 개인정보가 없는 예시다. */
object InterviewSupport {
    private val json = JsonMapper.builder().build()

    const val ANSWER = "주문 서비스의 응답 지연을 줄이려고 캐시를 도입했고, 평균 응답 시간을 40% 줄였습니다."

    data class Started(val session: Session, val postingId: Long, val interviewId: Long)

    /** 가입, 공고 등록(분석 완료), 면접 시작까지 */
    fun MockMvc.startedInterview(email: String = "user@example.com", questionCount: Int? = 3): Started {
        val session = signupSession(email)
        val postingId = registerPosting(session).postingId()
        val response = startInterview(session, postingId, questionCount)
        check(response.status == 202) { "면접 시작 실패: ${response.status} ${response.contentAsString}" }
        return Started(session, postingId, response.json()["id"].longValue())
    }

    fun MockMvc.startInterview(session: Session, postingId: Long, questionCount: Int? = 3): MockHttpServletResponse =
        post("/api/interviews") {
            cookie(session.accessCookie)
            contentType = MediaType.APPLICATION_JSON
            content = if (questionCount == null) """{"jobPostingId":$postingId}""" else """{"jobPostingId":$postingId,"questionCount":$questionCount}"""
        }.andReturn().response

    fun MockMvc.interview(session: Session, id: Long): JsonNode {
        val response = get("/api/interviews/$id") { cookie(session.accessCookie) }.andReturn().response
        check(response.status == 200) { "면접 조회 실패: ${response.status} ${response.contentAsString}" }
        return response.json()
    }

    fun MockMvc.submitAnswer(
        session: Session,
        id: Long,
        questionId: Long,
        text: String = ANSWER,
        key: String? = UUID.randomUUID().toString(),
    ): MockHttpServletResponse = post("/api/interviews/$id/answers") {
        cookie(session.accessCookie)
        key?.let { header("Idempotency-Key", it) }
        contentType = MediaType.APPLICATION_JSON
        content = json.writeValueAsString(mapOf("questionId" to questionId, "text" to text))
    }.andReturn().response

    /** 현재 질문에 답한다. 202가 아니면 실패 */
    fun MockMvc.answerCurrent(session: Session, id: Long, text: String = ANSWER): JsonNode {
        val current = interview(session, id)["currentQuestion"]
        check(!current.isNull) { "답할 질문이 없습니다: ${interview(session, id)}" }
        val response = submitAnswer(session, id, current["id"].longValue(), text)
        check(response.status == 202) { "답변 실패: ${response.status} ${response.contentAsString}" }
        return response.json()
    }

    fun MockMvc.abandon(session: Session, id: Long): MockHttpServletResponse =
        post("/api/interviews/$id/abandon") { cookie(session.accessCookie) }.andReturn().response

    fun MockHttpServletResponse.json(): JsonNode = json.readTree(contentAsString)

    /** 현재 질문의 (본 질문 번호, 꼬리 질문 차수) */
    fun JsonNode.position(): Pair<Int, Int>? =
        this["currentQuestion"].takeUnless { it.isNull }?.let { it["seq"].intValue() to it["followUpIndex"].intValue() }
}
