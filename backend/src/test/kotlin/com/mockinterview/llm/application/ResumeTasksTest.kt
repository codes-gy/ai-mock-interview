package com.mockinterview.llm.application

import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.ExperienceExtractionInput
import com.mockinterview.llm.application.task.ExperienceExtractionTask
import com.mockinterview.llm.application.task.GapAnalysisInput
import com.mockinterview.llm.application.task.GapAnalysisOutput
import com.mockinterview.llm.application.task.GapAnalysisTask
import com.mockinterview.llm.application.task.CompetencyEvidence
import com.mockinterview.llm.application.task.GeneratedQuestion
import com.mockinterview.llm.application.task.QuestionGenerationInput
import com.mockinterview.llm.application.task.QuestionGenerationOutput
import com.mockinterview.llm.application.task.QuestionGenerationTask
import com.mockinterview.llm.application.task.QuestionSource
import com.mockinterview.llm.application.task.ResumeForQuestions
import com.mockinterview.llm.domain.OutputSchema
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

/** 이력서 관련 LLM 작업 정의 (REQ-RES-02, 03, 04) */
class ResumeTasksTest {

    private val json = JsonMapper.builder().build()
    private val competencies = listOf(CompetencyRef("A", "a"), CompetencyRef("B", "b"), CompetencyRef("C", "c"))

    // ── 스키마 ─────────────────────────────────────────────────────────

    @Test
    fun `REQ-RES-03 불리언과 열거형 스키마는 다른 형식을 거부한다`() {
        OutputSchema.Bool().validate(json.readTree("true"), "$").shouldBeEmpty()
        OutputSchema.Bool().validate(json.readTree("\"true\""), "$").shouldNotBeEmpty()
        OutputSchema.Bool().validate(json.readTree("1"), "$").shouldNotBeEmpty()
        val source = OutputSchema.Enum(listOf("JD", "RESUME"))
        source.validate(json.readTree("\"RESUME\""), "$").shouldBeEmpty()
        source.validate(json.readTree("\"resume\""), "$").shouldNotBeEmpty()
        source.validate(json.readTree("3"), "$").shouldNotBeEmpty()
        source.toJsonSchema()["enum"] shouldBe listOf("JD", "RESUME")
    }

    // ── REQ-RES-02 경험 추출 ──────────────────────────────────────────

    @Test
    fun `REQ-RES-02 경험 추출은 이력서를 데이터 영역에 넣고 0–15개 경험을 받는다 (경험이 없는 이력서도 완료)`() {
        ExperienceExtractionTask.userData(ExperienceExtractionInput("결제 시스템 개발")).single().name shouldBe "resume"
        fun output(n: Int) = """{"experiences":[${(1..n).joinToString(",") { """{"title":"경험$it","description":"설명"}""" }}]}"""
        ExperienceExtractionTask.outputSchema.validate(json.readTree(output(0))).shouldBeEmpty()
        ExperienceExtractionTask.outputSchema.validate(json.readTree(output(1))).shouldBeEmpty()
        ExperienceExtractionTask.outputSchema.validate(json.readTree(output(15))).shouldBeEmpty()
        ExperienceExtractionTask.outputSchema.validate(json.readTree(output(16))).shouldNotBeEmpty()
    }

    // ── REQ-RES-03 부족 역량 분석 ─────────────────────────────────────

    private fun evidence(vararg items: Pair<String, Boolean>) =
        GapAnalysisOutput(items.map { (name, has) -> CompetencyEvidence(name, has, if (has) "근거" else "") })

    @Test
    fun `REQ-RES-03 부족 역량 분석은 공고의 모든 역량을 한 번씩 판단해야 한다`() {
        val input = GapAnalysisInput(competencies, listOf("결제 시스템: 장애 대응"))

        GapAnalysisTask.consistencyErrors(input, evidence("A" to true, "B" to false, "C" to true)).shouldBeEmpty()
        GapAnalysisTask.consistencyErrors(input, evidence("A" to true, "B" to false)).shouldNotBeEmpty()
        GapAnalysisTask.consistencyErrors(input, evidence("A" to true, "B" to false, "Z" to true)).shouldNotBeEmpty()
        GapAnalysisTask.consistencyErrors(input, evidence("A" to true, "A" to false, "C" to true)).shouldNotBeEmpty()
    }

    @Test
    fun `REQ-RES-03 근거가 있다고 하면서 근거 문장이 비어 있으면 거부한다`() {
        val input = GapAnalysisInput(competencies, listOf("경험"))
        val output = GapAnalysisOutput(
            listOf(CompetencyEvidence("A", true, " "), CompetencyEvidence("B", false, ""), CompetencyEvidence("C", false, "")),
        )

        GapAnalysisTask.consistencyErrors(input, output) shouldHaveSize 1
    }

    // ── REQ-RES-04 맞춤 질문 배분 ─────────────────────────────────────

    private val resume = ResumeForQuestions(
        experiences = listOf("결제 시스템: 장애 대응", "사내 메신저: 실시간 알림"),
        gapCompetencies = listOf("C"),
        minResumeQuestions = 2,
        minGapQuestions = 1,
    )

    private fun questions(vararg items: Pair<String, QuestionSource>) =
        QuestionGenerationOutput(items.mapIndexed { i, (c, s) -> GeneratedQuestion(c, "질문 $i", s) })

    @Test
    fun `REQ-RES-04 이력서가 있으면 경험 기반 질문 최소 개수와 부족 역량 질문 1개 이상을 지켜야 한다`() {
        val input = QuestionGenerationInput("공고", competencies, questionCount = 3, resumeText = "이력서", resume = resume)

        QuestionGenerationTask.consistencyErrors(
            input, questions("A" to QuestionSource.RESUME, "B" to QuestionSource.RESUME, "C" to QuestionSource.GAP),
        ).shouldBeEmpty()
        // 경험 기반이 1개뿐
        QuestionGenerationTask.consistencyErrors(
            input, questions("A" to QuestionSource.RESUME, "B" to QuestionSource.JD, "C" to QuestionSource.GAP),
        ).shouldNotBeEmpty()
        // 부족 역량 질문이 없음
        QuestionGenerationTask.consistencyErrors(
            input, questions("A" to QuestionSource.RESUME, "B" to QuestionSource.RESUME, "C" to QuestionSource.JD),
        ).shouldNotBeEmpty()
        // 부족 역량 질문이 부족 역량이 아닌 역량을 묻는다
        QuestionGenerationTask.consistencyErrors(
            input, questions("A" to QuestionSource.RESUME, "B" to QuestionSource.RESUME, "A" to QuestionSource.GAP),
        ).shouldNotBeEmpty()
    }

    @Test
    fun `REQ-RES-04 질문 출처는 생략할 수 있고 생략하면 공고 기반(JD)으로 본다`() {
        val text = """{"questions":[{"competency":"A","text":"질문 하나"}]}"""
        QuestionGenerationTask.outputSchema.validate(json.readTree(text)).shouldBeEmpty()
        QuestionGenerationTask.toOutput(json.readTree(text)).questions.single().source shouldBe QuestionSource.JD
        QuestionGenerationTask.outputSchema.validate(json.readTree("""{"questions":[{"competency":"A","text":"질문 하나","source":"OTHER"}]}"""))
            .shouldNotBeEmpty()
        @Suppress("UNCHECKED_CAST")
        val item = ((QuestionGenerationTask.outputSchema.toJsonSchema()["properties"] as Map<String, Any?>)["questions"] as Map<String, Any?>)["items"] as Map<String, Any?>
        item["required"] shouldBe listOf("competency", "text")
    }

    @Test
    fun `REQ-RES-04 이력서가 없으면 모든 질문이 공고 기반이어야 한다`() {
        val input = QuestionGenerationInput("공고", competencies, questionCount = 2)

        QuestionGenerationTask.consistencyErrors(input, questions("A" to QuestionSource.JD, "B" to QuestionSource.JD)).shouldBeEmpty()
        QuestionGenerationTask.consistencyErrors(input, questions("A" to QuestionSource.JD, "B" to QuestionSource.RESUME)).shouldNotBeEmpty()
    }

    @Test
    fun `REQ-RES-04 이력서 경험과 부족 역량은 데이터 영역에, 최소 개수는 작업 매개변수에 들어간다`() {
        val input = QuestionGenerationInput("공고", competencies, questionCount = 3, resumeText = "이력서", resume = resume)

        QuestionGenerationTask.userData(input).map { it.name } shouldBe listOf("job_posting", "competencies", "resume", "experiences")
        val params = QuestionGenerationTask.parameters(input)
        params["minResumeQuestions"] shouldBe 2
        params["minGapQuestions"] shouldBe 1
        params["gapCompetencies"] shouldBe listOf("C")
    }
}
