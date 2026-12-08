package com.mockinterview.jobposting

import com.mockinterview.support.AuthSupport.Session
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post

/** 공고 통합 테스트 도구. 공고 본문은 개인정보가 없는 예시 문장이다. */
object JobPostingSupport {

    /** 정확히 [length]자인 공고 본문 */
    fun postingText(length: Int = 120): String {
        val base = "백엔드 개발자를 찾습니다. Kotlin과 Spring Boot로 대규모 트래픽을 처리한 경험, 장애 대응과 협업 경험을 중요하게 봅니다. "
        return base.repeat(length / base.length + 1).take(length)
    }

    /** 테스트용 공고 주소. 본문을 함께 보내면 서버가 이 주소를 읽지 않는다 (ADR-017) */
    const val POSTING_URL = "https://jobs.example.com/postings/1"

    /**
     * 공고 등록. 기본은 주소와 본문을 함께 보내는 경로(페이지를 읽지 못했을 때 붙여 넣기)라서 서버가 페이지를 읽지 않는다.
     * 주소만 보내려면 [rawText]를 null로 둔다.
     */
    fun MockMvc.registerPosting(
        session: Session,
        rawText: String? = postingText(),
        jobRole: String? = null,
        years: Int? = null,
        url: String? = POSTING_URL,
    ): MockHttpServletResponse = post("/api/job-postings") {
        cookie(session.accessCookie)
        contentType = MediaType.APPLICATION_JSON
        content = buildString {
            append("{")
            append(listOfNotNull(url?.let { """"url":${json(it)}""" }, rawText?.let { """"rawText":${json(it)}""" }).joinToString(","))
            jobRole?.let { append(""","jobRole":${json(it)}""") }
            years?.let { append(""","yearsOfExperience":$it""") }
            append("}")
        }
    }.andReturn().response

    /** 등록 응답 본문에서 ID를 꺼낸다 */
    fun MockHttpServletResponse.postingId(): Long =
        Regex(""""id"\s*:\s*(\d+)""").find(contentAsString)?.groupValues?.get(1)?.toLong()
            ?: error("응답에 id가 없습니다: $status $contentAsString")

    private fun json(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
}
