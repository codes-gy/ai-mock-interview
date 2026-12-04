package com.mockinterview.jobposting

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.jobposting.application.QuestionSetService
import com.mockinterview.llm.application.LlmCallRecorder
import com.mockinterview.llm.application.LlmClient
import com.mockinterview.llm.application.LlmClientSelector
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmProperties
import com.mockinterview.llm.application.LlmRequest
import com.mockinterview.llm.application.LlmResponse
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.Sleeper
import com.mockinterview.llm.application.pipeline.LlmInputFilter
import com.mockinterview.llm.application.pipeline.LlmOutputFilter
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.time.Clock

/**
 * 게이트웨이 뒤의 클라이언트를 테스트용으로 바꿔, 가짜 LLM 시나리오로는 만들 수 없는 출력(역량 2개나 9개, 중복 질문)과
 * 데모 계정의 가짜 LLM 강제(forceFake)를 검증한다. 게이트웨이 자체(필터, 스키마 검증, 기록)는 운영 구현 그대로다.
 */
@Import(JobPostingLlmRoutingIntegrationTest.Config::class)
class JobPostingLlmRoutingIntegrationTest : IntegrationTest() {

    /** 작업별로 미리 넣어 둔 응답을 차례로 돌려주고, 없으면 올바른 기본 응답을 돌려준다. */
    class ProgrammableLlmClient(override val provider: String) : LlmClient {
        val requests = mutableListOf<LlmRequest>()
        private val scripted = mutableMapOf<LlmTaskType, ArrayDeque<String>>()

        @Synchronized
        fun reply(task: LlmTaskType, vararg texts: String) {
            scripted.getOrPut(task) { ArrayDeque() }.addAll(texts)
        }

        @Synchronized
        fun reset() {
            requests.clear()
            scripted.clear()
        }

        @Synchronized
        override fun complete(request: LlmRequest): LlmResponse {
            requests += request
            val text = scripted[request.task]?.removeFirstOrNull() ?: defaultReply(request)
            return LlmResponse(text, 10, 20, provider)
        }

        private fun defaultReply(request: LlmRequest): String = when (request.task) {
            LlmTaskType.COMPETENCY_EXTRACTION -> competencies(4)
            LlmTaskType.QUESTION_GENERATION -> {
                val count = (request.parameters["questionCount"] as Number).toInt()
                val names = (request.parameters["competencies"] as List<*>).map { it.toString() }
                questions((1..count).map { names[(it - 1) % names.size] to "질문 $it 번입니다. 경험을 말해 주세요." })
            }
            else -> error("이 테스트는 ${request.task}를 쓰지 않는다")
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class Config {
        @Bean fun fakeSide() = ProgrammableLlmClient("fake-side")
        @Bean fun realSide() = ProgrammableLlmClient("real-side")

        /** 운영 게이트웨이와 같은 구성에, 클라이언트만 바꾼다. real이 있는 상태 = LLM_PROVIDER=real */
        @Bean
        @Primary
        fun routingGateway(
            properties: LlmProperties,
            @Qualifier("fakeSide") fake: ProgrammableLlmClient,
            @Qualifier("realSide") real: ProgrammableLlmClient,
            inputFilters: List<LlmInputFilter>,
            outputFilters: List<LlmOutputFilter>,
            recorder: LlmCallRecorder,
            clock: Clock,
            jsonMapper: JsonMapper,
        ) = LlmGateway(properties, LlmClientSelector(fake, real), inputFilters, outputFilters, recorder, clock, jsonMapper, Sleeper { })
    }

    @Autowired @Qualifier("fakeSide") lateinit var fakeSide: ProgrammableLlmClient
    @Autowired @Qualifier("realSide") lateinit var realSide: ProgrammableLlmClient
    @Autowired lateinit var questionSets: QuestionSetService

    @BeforeEach
    fun resetClients() {
        fakeSide.reset()
        realSide.reset()
    }

    private fun status(id: Long) =
        jdbc.queryForObject("SELECT analysis_status FROM job_postings WHERE id = ?", String::class.java, id)

    private fun competencyCount(id: Long) =
        jdbc.queryForObject("SELECT COUNT(*) FROM competencies WHERE job_posting_id = ?", Long::class.java, id)

    // ───────────── REQ-AUTH-05 forceFake ─────────────

    @Test
    fun `REQ-AUTH-05 REQ-JD-02 LLM_PROVIDER가 real이어도 데모 사용자의 역량 추출은 가짜 LLM으로 호출된다`() {
        val demo = mockMvc.post("/api/auth/demo").andReturn().response.session()

        val id = mockMvc.registerPosting(demo).postingId()

        status(id) shouldBe "DONE"
        fakeSide.requests shouldHaveSize 1
        realSide.requests shouldHaveSize 0
    }

    @Test
    fun `REQ-AUTH-05 REQ-JD-02 일반 사용자는 real 설정이면 실제 LLM으로 호출된다`() {
        val user = mockMvc.signupSession("user@example.com")

        mockMvc.registerPosting(user)

        realSide.requests shouldHaveSize 1
        fakeSide.requests shouldHaveSize 0
    }

    @Test
    fun `REQ-AUTH-05 REQ-JD-03 데모 사용자의 질문 세트 생성도 가짜 LLM으로 호출된다`() {
        val demoSession = mockMvc.post("/api/auth/demo").andReturn().response.session()
        val id = mockMvc.registerPosting(demoSession).postingId()
        val demoId = jdbc.queryForObject("SELECT id FROM users WHERE is_demo", Long::class.java)!!
        fakeSide.reset()

        questionSets.generateQuestionSet(CurrentUser(demoId, "demo@mock-interview.app", isAdmin = false, isDemo = true), id)

        fakeSide.requests.single().task shouldBe LlmTaskType.QUESTION_GENERATION
        realSide.requests shouldHaveSize 0
    }

    // ───────────── REQ-JD-02 역량 3–8개 ─────────────

    @Test
    fun `REQ-JD-02 REQ-LLM-03 역량이 2개인 출력은 스키마 검증으로 거부되어 재요청 후 FAILED`() {
        val user = mockMvc.signupSession("user@example.com")
        realSide.reply(LlmTaskType.COMPETENCY_EXTRACTION, competencies(2), competencies(2))

        val id = mockMvc.registerPosting(user).postingId()

        status(id) shouldBe "FAILED"
        competencyCount(id) shouldBe 0L
        realSide.requests shouldHaveSize 2
    }

    @Test
    fun `REQ-JD-02 REQ-LLM-03 역량이 9개인 출력은 스키마 검증으로 거부되어 재요청 후 FAILED`() {
        val user = mockMvc.signupSession("user@example.com")
        realSide.reply(LlmTaskType.COMPETENCY_EXTRACTION, competencies(9), competencies(9))

        val id = mockMvc.registerPosting(user).postingId()

        status(id) shouldBe "FAILED"
        competencyCount(id) shouldBe 0L
    }

    @Test
    fun `REQ-JD-02 역량 3개와 8개는 경계 안이므로 그대로 저장된다`() {
        val user = mockMvc.signupSession("user@example.com")
        realSide.reply(LlmTaskType.COMPETENCY_EXTRACTION, competencies(3), competencies(8))

        val three = mockMvc.registerPosting(user).postingId()
        val eight = mockMvc.registerPosting(user).postingId()

        competencyCount(three) shouldBe 3L
        competencyCount(eight) shouldBe 8L
        jdbc.queryForList("SELECT name, description, weight FROM competencies WHERE job_posting_id = ? ORDER BY seq", three)
            .first() shouldBe mapOf("name" to "역량 1", "description" to "역량 1의 설명", "weight" to 10)
    }

    @Test
    fun `REQ-JD-02 REQ-LLM-03 2개짜리 출력 뒤 재요청이 올바르면 DONE`() {
        val user = mockMvc.signupSession("user@example.com")
        realSide.reply(LlmTaskType.COMPETENCY_EXTRACTION, competencies(2), competencies(5))

        val id = mockMvc.registerPosting(user).postingId()

        status(id) shouldBe "DONE"
        competencyCount(id) shouldBe 5L
    }

    // ───────────── REQ-JD-03 중복과 연결 ─────────────

    private fun analyzed(): Pair<CurrentUser, Long> {
        val session = mockMvc.signupSession("user@example.com")
        val id = mockMvc.registerPosting(session).postingId()
        val userId = jdbc.queryForObject("SELECT id FROM users WHERE email = 'user@example.com'", Long::class.java)!!
        realSide.reset()
        return CurrentUser(userId, "user@example.com", isAdmin = false, isDemo = false) to id
    }

    @Test
    fun `REQ-JD-03 중복 질문이 있는 출력은 버리고 다시 받아 중복 없는 세트를 돌려준다`() {
        val (user, id) = analyzed()
        realSide.reply(
            LlmTaskType.QUESTION_GENERATION,
            questions(listOf("역량 1" to "같은 질문입니다?", "역량 2" to "같은 질문입니다?", "역량 3" to "다른 질문입니다?")),
        )

        val set = questionSets.generateQuestionSet(user, id, questionCount = 3)

        set.questions.map { it.text }.toSet() shouldHaveSize 3
        realSide.requests shouldHaveSize 2
    }

    @Test
    fun `REQ-JD-03 공백만 다른 중복 질문이 계속 오면 세트를 만들지 않고 실패로 알린다`() {
        val (user, id) = analyzed()
        val nearDuplicate = questions(listOf("역량 1" to "Kafka를  써 본 경험은?", "역량 2" to "Kafka를 써 본 경험은?", "역량 3" to "다른 질문입니다?"))
        realSide.reply(LlmTaskType.QUESTION_GENERATION, nearDuplicate, nearDuplicate)

        shouldThrow<LlmUnavailableException> { questionSets.generateQuestionSet(user, id, questionCount = 3) }
    }

    @Test
    fun `REQ-JD-03 추출되지 않은 역량에 연결된 질문은 받아들이지 않는다`() {
        val (user, id) = analyzed()
        val unknown = questions(listOf("역량 1" to "질문 하나?", "없는 역량" to "질문 둘?", "역량 2" to "질문 셋?"))
        realSide.reply(LlmTaskType.QUESTION_GENERATION, unknown, unknown)

        shouldThrow<LlmUnavailableException> { questionSets.generateQuestionSet(user, id, questionCount = 3) }
    }

    companion object {
        fun competencies(count: Int) =
            """{"competencies":[${(1..count).joinToString(",") { """{"name":"역량 $it","description":"역량 ${it}의 설명","weight":10}""" }}]}"""

        fun questions(items: List<Pair<String, String>>) =
            """{"questions":[${items.joinToString(",") { (c, t) -> """{"competency":"$c","text":"$t"}""" }}]}"""
    }
}
