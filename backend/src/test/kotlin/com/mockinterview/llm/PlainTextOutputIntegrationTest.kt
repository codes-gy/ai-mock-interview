package com.mockinterview.llm

import com.mockinterview.common.events.UserEventHub
import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.evaluation.EvaluationSupport.reportJson
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.json
import com.mockinterview.jobposting.JobPostingSupport.postingId
import com.mockinterview.jobposting.JobPostingSupport.postingText
import com.mockinterview.jobposting.JobPostingSupport.registerPosting
import com.mockinterview.llm.domain.PlainTextRules
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import com.mockinterview.resume.infra.TestPdfs
import org.springframework.mock.web.MockMultipartFile

/**
 * AI 문장의 화면 문구 규칙 (REQ-LLM-07, Issue #87). 실제 Claude 응답에서 역량 설명에 가운뎃점이 들어간 결함을
 * 가짜 LLM `decorated-text` 시나리오로 재현한다. 공고 분석, 이력서 분석과 부족 역량, 면접 질문과 꼬리 질문, 채점까지
 * 모두 거친 뒤 저장된 AI 문장과 API 응답에 금지 문자가 없고, 사용자가 쓴 글은 그대로인지 본다.
 */
class PlainTextOutputIntegrationTest : IntegrationTest() {

    @Autowired lateinit var fake: FakeLlmClient
    @Autowired lateinit var hub: UserEventHub

    private val dot = PlainTextRules.MIDDLE_DOT

    // 사용자가 직접 쓴 글. 가운뎃점이 있어도 바꾸지 않아야 한다
    private val postingNote = " 우대: 주문${dot}결제 도메인 경험"
    private val resumeNote = "경력: 결제 시스템 개편(주문${dot}결제 API 응답 시간 40% 단축), 사내 메신저 알림 서버 설계"
    private val answerNote = "주문${dot}결제 API를 캐시로 개선해 응답 시간을 40% 줄였습니다."

    @BeforeEach
    fun decorated() {
        fake.reset()
        fake.useScenario(FakeLlmScenario.DECORATED_TEXT)
    }

    @AfterEach
    fun cleanUp() {
        fake.reset()
        hub.closeAll()
    }

    /** 저장된 AI 문장 열 (테이블.열) */
    private val aiTextColumns = listOf(
        "competencies" to "name",
        "competencies" to "description",
        "questions" to "text",
        "questions" to "competency_name",
        "resume_experiences" to "title",
        "resume_experiences" to "description",
        "resume_competency_evidence" to "evidence",
        "evaluation_questions" to "rationale",
        "evaluation_questions" to "feedback",
        "evaluation_questions" to "improved_answer",
        "evaluation_strengths" to "text",
        "evaluation_weaknesses" to "text",
    )

    private fun storedValues(table: String, column: String): List<String> =
        jdbc.queryForList("SELECT $column FROM $table", String::class.java).filterNotNull()

    /** 응답 본문에서 사용자가 쓴 글을 뺀 나머지에 금지 문자가 없어야 한다 */
    private fun String.withoutUserText() = listOf(postingNote.trim(), resumeNote, answerNote).fold(this) { acc, s -> acc.replace(s, "") }

    @Test
    fun `REQ-LLM-07 모델이 금지 문자를 섞어 답해도 저장된 AI 문장과 API 응답에는 남지 않고 사용자 글은 그대로다`() {
        val user = mockMvc.signupSession("plain@example.com")

        // 공고 분석 (역량 추출)
        val postingId = mockMvc.registerPosting(user, rawText = postingText() + postingNote).postingId()
        val posting = mockMvc.get("/api/job-postings/$postingId") { cookie(user.accessCookie) }.andReturn().response
        posting.status shouldBe 200
        posting.json()["analysisStatus"].stringValue() shouldBe "DONE"

        // 이력서 분석 (경험 추출), 부족 역량 분석
        val resumeId = mockMvc.multipart("/api/resumes") {
            cookie(user.accessCookie)
            // 이력서는 PDF로만 받는다(ADR-016). 사용자 글은 그 문장을 담은 한글 PDF로 올린다
            file(MockMultipartFile("file", "resume.pdf", "application/pdf", TestPdfs.korean(resumeNote)))
            param("title", "내 이력서") // 제목을 비우면 본문 앞부분(사용자 글)으로 정해진다
        }.andReturn().response.json()["id"].longValue()
        val resume = mockMvc.get("/api/resumes/$resumeId") { cookie(user.accessCookie) }.andReturn().response
        resume.json()["analysisStatus"].stringValue() shouldBe "DONE"
        mockMvc.post("/api/resumes/$resumeId/gap-analyses") {
            cookie(user.accessCookie)
            contentType = MediaType.APPLICATION_JSON
            content = """{"jobPostingId":$postingId}"""
        }.andReturn().response.status shouldBe 202
        val gap = mockMvc.get("/api/resumes/$resumeId/gap-analyses/$postingId") { cookie(user.accessCookie) }.andReturn().response
        gap.json()["status"].stringValue() shouldBe "DONE"

        // 면접 (질문 생성, 꼬리 질문)과 채점
        val start = mockMvc.post("/api/interviews") {
            cookie(user.accessCookie)
            contentType = MediaType.APPLICATION_JSON
            content = """{"jobPostingId":$postingId,"questionCount":3,"resumeId":$resumeId}"""
        }.andReturn().response
        start.status shouldBe 202
        val interviewId = start.json()["id"].longValue()
        val firstQuestion = mockMvc.interview(user, interviewId)["currentQuestion"]["text"].stringValue()
        mockMvc.finishInterview(user, interviewId, followUpAnswer = answerNote)
        val interviewView = mockMvc.get("/api/interviews/$interviewId") { cookie(user.accessCookie) }.andReturn().response
        val report = mockMvc.reportJson(user, interviewId)
        report["status"].stringValue() shouldBe "EVALUATED"

        // 저장된 AI 문장
        aiTextColumns.forEach { (table, column) ->
            val values = storedValues(table, column)
            withClue("$table.$column") { values.shouldNotBeEmpty() }
            withClue("$table.$column") { values.filter { PlainTextRules.hasForbidden(it) }.shouldBeEmpty() }
        }
        storedValues("competencies", "description").first() shouldContain "주문, 결제"
        // 질문의 역량 이름은 정리된 역량 이름을 그대로 참조한다
        (storedValues("competencies", "name").toSet().containsAll(storedValues("questions", "competency_name"))) shouldBe true
        PlainTextRules.hasForbidden(firstQuestion) shouldBe false

        // API 응답
        listOf(posting, resume, gap, interviewView).forEach { response ->
            val body = response.contentAsString
            withClue(body) { PlainTextRules.hasForbidden(body.withoutUserText()) shouldBe false }
        }
        PlainTextRules.hasForbidden(report.toString().withoutUserText()) shouldBe false

        // 사용자가 쓴 글은 바꾸지 않는다
        jdbc.queryForObject("SELECT raw_text FROM job_postings WHERE id = ?", String::class.java, postingId) shouldContain postingNote.trim()
        posting.contentAsString shouldContain postingNote.trim()
        jdbc.queryForObject("SELECT masked_text FROM resumes WHERE id = ?", String::class.java, resumeId) shouldContain resumeNote
        storedValues("answers", "text_masked") shouldContainValue answerNote
    }

    private infix fun List<String>.shouldContainValue(value: String) = withClue("$this 에 $value 가 없습니다") { contains(value) shouldBe true }
}
