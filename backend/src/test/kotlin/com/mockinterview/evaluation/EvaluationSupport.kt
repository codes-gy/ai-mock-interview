package com.mockinterview.evaluation

import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.support.AuthSupport.Session
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import tools.jackson.databind.JsonNode

/** 평가 통합 테스트 도구 */
object EvaluationSupport {

    /** 면접이 끝날 때까지 답한다. [answerMain]이 false인 본 질문은 건너뛴다. 꼬리 질문에는 [followUpAnswer]로 답한다 */
    fun MockMvc.finishInterview(
        session: Session,
        id: Long,
        answerMain: (seq: Int) -> Boolean = { true },
        followUpAnswer: String = "그 일에서 제가 맡은 역할은 캐시 설계였고 응답 시간을 40% 줄였습니다.",
        /** 현재 질문이 (본 질문 번호, 꼬리 질문 차수) 조건에 맞으면 답하지 않고 멈춘다 */
        stopBefore: (seq: Int, followUp: Int) -> Boolean = { _, _ -> false },
    ) {
        while (true) {
            val view = interview(session, id)
            if (view["status"].stringValue() != "IN_PROGRESS") return
            val current = view["currentQuestion"]
            check(!current.isNull) { "답할 질문이 없습니다: $view" }
            if (stopBefore(current["seq"].intValue(), current["followUpIndex"].intValue())) return
            val text = if (current["followUpIndex"].intValue() > 0) followUpAnswer
            else if (answerMain(current["seq"].intValue())) "주문 서비스의 응답 지연을 줄이려고 캐시를 도입했고 평균 응답 시간을 40% 줄였습니다."
            else ""
            answerCurrent(session, id, text)
        }
    }

    /**
     * 마지막 질문(3번)을 남기고 답한 뒤, [beforeLast]를 실행하고 마지막 질문을 건너뛰어 면접을 끝낸다.
     * 마지막 질문은 건너뛰므로 꼬리 질문 작업 없이 바로 평가가 시작된다(가짜 LLM 시나리오를 평가에만 걸 수 있다).
     */
    fun MockMvc.finishWithLastSkipped(session: Session, id: Long, questionCount: Int = 3, beforeLast: () -> Unit) {
        finishInterview(session, id, stopBefore = { seq, followUp -> seq == questionCount && followUp == 0 })
        beforeLast()
        answerCurrent(session, id, "")
    }

    fun MockMvc.report(session: Session, id: Long): MockHttpServletResponse =
        get("/api/interviews/$id/report") { cookie(session.accessCookie) }.andReturn().response

    fun MockMvc.reportJson(session: Session, id: Long): JsonNode {
        val response = report(session, id)
        check(response.status == 200) { "리포트 조회 실패: ${response.status} ${response.contentAsString}" }
        return response.json()
    }

    fun MockMvc.retry(session: Session, id: Long): MockHttpServletResponse =
        post("/api/interviews/$id/report/retry") { cookie(session.accessCookie) }.andReturn().response
}
