package com.mockinterview.llm.application

import com.mockinterview.llm.application.task.AnswerScoringInput
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.application.task.CompetencyEvidence
import com.mockinterview.llm.application.task.CompetencyExtractionInput
import com.mockinterview.llm.application.task.CompetencyExtractionTask
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.ExperienceExtractionInput
import com.mockinterview.llm.application.task.ExperienceExtractionTask
import com.mockinterview.llm.application.task.FollowUpQuestionInput
import com.mockinterview.llm.application.task.FollowUpQuestionTask
import com.mockinterview.llm.application.task.GapAnalysisInput
import com.mockinterview.llm.application.task.GapAnalysisOutput
import com.mockinterview.llm.application.task.GapAnalysisTask
import com.mockinterview.llm.application.task.GeneratedQuestion
import com.mockinterview.llm.application.task.LlmTask
import com.mockinterview.llm.application.task.PromptBuilder
import com.mockinterview.llm.application.task.QuestionGenerationInput
import com.mockinterview.llm.application.task.QuestionGenerationOutput
import com.mockinterview.llm.application.task.QuestionGenerationTask
import com.mockinterview.llm.application.task.ScoringQuestion
import com.mockinterview.llm.domain.PlainTextRules
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.llm.infra.fake.FakeLlmScenario
import com.mockinterview.support.MutableClock
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

/**
 * 게이트웨이 출력 단계의 문구 규칙 정리 (REQ-LLM-07, Issue #87). 실제 모델이 "주문(가운뎃점)결제"처럼 답한 경우를
 * 가짜 LLM `decorated-text` 시나리오로 재현하고, 작업 결과의 AI 문장 필드에 금지 문자가 남지 않는지 본다.
 */
class PlainTextOutputTest {

    private val dot = PlainTextRules.MIDDLE_DOT
    private val fake = FakeLlmClient(JsonMapper.builder().build())
    private val gateway = LlmGateway(
        LlmProperties(), LlmClientSelector(fake, null), emptyList(), emptyList(),
        InMemoryRecorder(), MutableClock(), JsonMapper.builder().build(), RecordingSleeper(),
    )
    private val ctx = LlmCallContext(userId = 1L)
    private val competencies = listOf(CompetencyRef("문제 해결", "a"), CompetencyRef("협업과 소통", "b"))

    private val tasks: List<LlmTask<*, *>> = listOf(
        CompetencyExtractionTask, QuestionGenerationTask, ExperienceExtractionTask, GapAnalysisTask, FollowUpQuestionTask, AnswerScoringTask,
    )

    @BeforeEach
    fun decorated() = fake.useScenario(FakeLlmScenario.DECORATED_TEXT)

    private fun List<String>.shouldBePlain() {
        filter { PlainTextRules.hasForbidden(it) }.shouldBeEmpty()
    }

    @Test
    fun `REQ-LLM-07 decorated-text 시나리오의 원래 응답에는 금지 문자가 들어 있다`() {
        val request = LlmRequest(
            com.mockinterview.llm.application.task.LlmTaskType.FOLLOW_UP_QUESTION, "v", "system", "user", emptyMap(), LlmEffort.LOW, 100,
        )
        PlainTextRules.hasForbidden(fake.complete(request).text) shouldBe true
    }

    @Test
    fun `REQ-LLM-07 역량 추출 결과의 이름과 설명에 금지 문자가 남지 않는다`() {
        val out = gateway.execute(CompetencyExtractionTask, CompetencyExtractionInput("공고 본문"), ctx)

        out.competencies.flatMap { listOf(it.name, it.description) }.shouldBePlain()
        out.competencies.first().description shouldContain "주문, 결제, 발견, 정의, 개선"
        out.competencies.first().name shouldBe "문제 해결, 핵심"
    }

    @Test
    fun `REQ-LLM-07 질문 생성 결과의 질문 문장에 금지 문자가 남지 않고 역량 참조는 그대로다`() {
        val out = gateway.execute(QuestionGenerationTask, QuestionGenerationInput("공고", competencies, questionCount = 3), ctx)

        out.questions.map { it.text }.shouldBePlain()
        out.questions.map { it.competency }.toSet() shouldBe competencies.map { it.name }.toSet()
    }

    @Test
    fun `REQ-LLM-07 경험 추출, 부족 역량 분석, 꼬리 질문 결과에 금지 문자가 남지 않는다`() {
        val experiences = gateway.execute(ExperienceExtractionTask, ExperienceExtractionInput("이력서 본문"), ctx)
        experiences.experiences.flatMap { listOf(it.title, it.description) }.shouldBePlain()

        val gap = gateway.execute(GapAnalysisTask, GapAnalysisInput(competencies, listOf("결제 시스템 개편: 설명")), ctx)
        gap.evidence.map { it.evidence }.shouldBePlain()
        gap.evidence.map { it.competency } shouldBe competencies.map { it.name }

        gateway.execute(FollowUpQuestionTask, FollowUpQuestionInput("문제 해결", "질문", "답변"), ctx).question.let { listOf(it) }.shouldBePlain()
    }

    @Test
    fun `REQ-LLM-07 채점 결과의 근거, 피드백, 개선 답안, 강점, 약점에 금지 문자가 남지 않는다`() {
        val input = AnswerScoringInput(competencies, listOf(ScoringQuestion("문제 해결", "질문1", "답변1"), ScoringQuestion("협업과 소통", "질문2", "답변2")))

        val out = gateway.execute(AnswerScoringTask, input, ctx)

        out.scores shouldHaveSize 2
        out.scores.flatMap { listOf(it.rationale, it.feedback, it.improvedAnswer) }.shouldBePlain()
        (out.strengths + out.weaknesses).shouldBePlain()
        out.strengths.single() shouldBe "상황을 구조적으로 설명함 주문, 결제, 발견, 정의, 개선"
    }

    @Test
    fun `REQ-LLM-07 사용자 입력은 바꾸지 않고 그대로 모델에 보낸다`() {
        val answer = "주문${dot}결제 API를 맡았습니다"

        gateway.execute(FollowUpQuestionTask, FollowUpQuestionInput("문제 해결", "질문", answer), ctx)

        fake.receivedRequests().single().userPrompt shouldContain answer
    }

    @Test
    fun `REQ-LLM-07 입력과 맞춰 보는 역량 참조 필드는 정리하지 않는다`() {
        val name = "주문${dot}결제"
        QuestionGenerationTask.withPlainText(QuestionGenerationOutput(listOf(GeneratedQuestion(name, "질문${dot}하나"))))
            .questions.single() shouldBe GeneratedQuestion(name, "질문, 하나")
        GapAnalysisTask.withPlainText(GapAnalysisOutput(listOf(CompetencyEvidence(name, true, "근거${dot}경험"))))
            .evidence.single() shouldBe CompetencyEvidence(name, true, "근거, 경험")
    }

    @Test
    fun `REQ-LLM-07 모든 작업의 시스템 프롬프트에 문구 규칙이 들어간다`() {
        tasks.forEach { PromptBuilder.systemPrompt(it) shouldContain PromptBuilder.WRITING_RULES }
        PlainTextRules.hasForbidden(PromptBuilder.WRITING_RULES) shouldBe false
    }
}
