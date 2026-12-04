package com.mockinterview.jobposting

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.jobposting.application.QuestionSetService
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeIn
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

/** 질문 세트 생성 (REQ-JD-03, 04). 면접 시작(#9)이 이 서비스를 부른다. */
class QuestionSetIntegrationTest : IntegrationTest() {

    @Autowired lateinit var questionSets: QuestionSetService
    @Autowired lateinit var fake: FakeLlmClient

    @AfterEach
    fun resetFake() = fake.reset()

    private fun userOf(email: String, id: Long) = CurrentUser(id = id, email = email, isAdmin = false, isDemo = false)

    /** 가입 + 분석 완료된 공고 */
    private fun analyzedPosting(email: String = "user@example.com", jobRole: String? = null, years: Int? = null): Pair<CurrentUser, Long> {
        val session = mockMvc.signupSession(email)
        val userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, email)!!
        val postingId = mockMvc.registerPosting(session, jobRole = jobRole, years = years).postingId()
        fake.reset()
        return userOf(email, userId) to postingId
    }

    private fun competencyIds(postingId: Long) =
        jdbc.queryForList("SELECT id FROM competencies WHERE job_posting_id = ?", Long::class.java, postingId)

    @Test
    fun `REQ-JD-03 질문 수를 정하지 않으면 기본 5개를 만들고 모든 질문이 그 공고의 역량에 연결된다`() {
        val (user, postingId) = analyzedPosting()

        val set = questionSets.generateQuestionSet(user, postingId)

        set.questions shouldHaveSize 5
        val ids = competencyIds(postingId)
        set.questions.forEach { it.competencyId shouldBeIn ids }
        set.questions.map { it.seq } shouldBe (1..5).toList()
        set.questions.map { it.text }.toSet() shouldHaveSize 5 // 같은 세트 안에 중복 없음
    }

    @Test
    fun `REQ-JD-03 질문 수 경계 - 3개와 10개는 만들고 2개와 11개는 400 VALIDATION_FAILED`() {
        val (user, postingId) = analyzedPosting()

        questionSets.generateQuestionSet(user, postingId, questionCount = 3).questions shouldHaveSize 3
        questionSets.generateQuestionSet(user, postingId, questionCount = 10).questions shouldHaveSize 10
        fake.reset()

        listOf(2, 11).forEach { count ->
            shouldThrow<BusinessException> { questionSets.generateQuestionSet(user, postingId, questionCount = count) }
                .code shouldBe ErrorCode.VALIDATION_FAILED
        }
        fake.receivedRequests() shouldHaveSize 0 // 범위 밖이면 LLM을 부르지 않는다
    }

    @Test
    fun `REQ-JD-03 10개를 만들어도 같은 세트 안에 중복 질문이 없다`() {
        val (user, postingId) = analyzedPosting()

        val texts = questionSets.generateQuestionSet(user, postingId, questionCount = 10).questions.map { it.text }

        texts.map { it.trim().lowercase() }.toSet() shouldHaveSize 10
    }

    @Test
    fun `REQ-JD-04 선택한 직무와 연차, 추출된 역량이 질문 생성 요청에 포함된다`() {
        val (user, postingId) = analyzedPosting(jobRole = "프론트엔드 개발자", years = 2)

        questionSets.generateQuestionSet(user, postingId, questionCount = 4)

        val request = fake.receivedRequests().single()
        request.task shouldBe LlmTaskType.QUESTION_GENERATION
        request.parameters["jobRole"] shouldBe "프론트엔드 개발자"
        request.parameters["yearsOfExperience"] shouldBe 2
        request.parameters["questionCount"] shouldBe 4
        val names = jdbc.queryForList("SELECT name FROM competencies WHERE job_posting_id = ? ORDER BY seq", String::class.java, postingId)
        request.parameters["competencies"] shouldBe names
    }

    @Test
    fun `REQ-JD-03 분석이 끝나지 않은 공고로는 만들 수 없다 (409 INVALID_STATE)`() {
        val session = mockMvc.signupSession("user@example.com")
        val userId = jdbc.queryForObject("SELECT id FROM users WHERE email = ?", Long::class.java, "user@example.com")!!
        jobExecutor.hold()
        val pending = mockMvc.registerPosting(session).postingId()

        shouldThrow<BusinessException> { questionSets.generateQuestionSet(userOf("user@example.com", userId), pending) }
            .code shouldBe ErrorCode.INVALID_STATE
    }

    @Test
    fun `REQ-AUTH-03 REQ-JD-03 다른 사용자의 공고로는 만들 수 없다 (404)`() {
        val (_, postingId) = analyzedPosting("owner@example.com")
        val (other, _) = analyzedPosting("other@example.com")

        shouldThrow<BusinessException> { questionSets.generateQuestionSet(other, postingId) }
            .code shouldBe ErrorCode.NOT_FOUND
    }

    @Test
    fun `REQ-JD-03 REQ-LLM-03 LLM이 계속 깨진 응답을 주면 LlmUnavailableException으로 알린다 (보상은 호출한 면접 모듈 몫)`() {
        val (user, postingId) = analyzedPosting()
        fake.useScenario(FakeLlmScenario.MALFORMED_JSON)

        shouldThrow<LlmUnavailableException> { questionSets.generateQuestionSet(user, postingId) }
    }
}
