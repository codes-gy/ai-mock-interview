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

    fun MockMvc.registerPosting(
        session: Session,
        rawText: String = postingText(),
        jobRole: String? = null,
        years: Int? = null,
    ): MockHttpServletResponse = post("/api/job-postings") {
        cookie(session.accessCookie)
        contentType = MediaType.APPLICATION_JSON
        content = buildString {
            append("""{"rawText":${json(rawText)}""")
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
