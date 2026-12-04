package com.mockinterview.interview

import com.mockinterview.interview.InterviewSupport.answerCurrent
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.interview.InterviewSupport.startInterview
import com.mockinterview.jobposting.JobPostingLlmRoutingIntegrationTest
import com.mockinterview.jobposting.JobPostingLlmRoutingIntegrationTest.ProgrammableLlmClient
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Import
import org.springframework.test.web.servlet.post

/**
 * LLM_PROVIDER=real과 같은 구성에서 데모 사용자의 면접 LLM 호출(질문 세트, 꼬리 질문)이 가짜 LLM으로 가는지 본다 (REQ-AUTH-05).
 */
@Import(JobPostingLlmRoutingIntegrationTest.Config::class)
class InterviewLlmRoutingIntegrationTest : IntegrationTest() {

    @Autowired @Qualifier("fakeSide") lateinit var fakeSide: ProgrammableLlmClient
    @Autowired @Qualifier("realSide") lateinit var realSide: ProgrammableLlmClient

    @BeforeEach
    fun resetClients() {
        fakeSide.reset()
        realSide.reset()
    }

    private val followUp = """{"question":"그때 본인이 맡은 역할은 무엇이었나요?"}"""

    @Test
    fun `REQ-AUTH-05 REQ-ITV-01 REQ-ITV-03 데모 사용자의 질문 세트와 꼬리 질문은 가짜 LLM으로 호출한다`() {
        val demo = mockMvc.post("/api/auth/demo").andReturn().response.session()
        val postingId = mockMvc.registerPosting(demo).postingId()
        fakeSide.reply(LlmTaskType.FOLLOW_UP_QUESTION, followUp)

        val id = mockMvc.startInterview(demo, postingId).json()["id"].longValue()
        mockMvc.answerCurrent(demo, id)

        fakeSide.requests.map { it.task } shouldBe listOf(
            LlmTaskType.COMPETENCY_EXTRACTION, LlmTaskType.QUESTION_GENERATION, LlmTaskType.FOLLOW_UP_QUESTION,
        )
        realSide.requests shouldHaveSize 0
    }

    @Test
    fun `REQ-AUTH-05 REQ-ITV-03 일반 사용자의 꼬리 질문은 설정된 실제 LLM으로 호출한다`() {
        val user = mockMvc.signupSession("user@example.com")
        val postingId = mockMvc.registerPosting(user).postingId()
        realSide.reply(LlmTaskType.FOLLOW_UP_QUESTION, followUp)

        val id = mockMvc.startInterview(user, postingId).json()["id"].longValue()
        mockMvc.answerCurrent(user, id)

        realSide.requests.last().task shouldBe LlmTaskType.FOLLOW_UP_QUESTION
        fakeSide.requests shouldHaveSize 0
    }
}
