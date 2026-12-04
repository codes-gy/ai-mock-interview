package com.mockinterview.privacy

import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.task.AnswerScoringInput
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.application.task.CompetencyExtractionInput
import com.mockinterview.llm.application.task.CompetencyExtractionTask
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.FollowUpQuestionInput
import com.mockinterview.llm.application.task.FollowUpQuestionTask
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.application.task.QuestionGenerationInput
import com.mockinterview.llm.application.task.QuestionGenerationTask
import com.mockinterview.llm.application.task.ScoringQuestion
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

/**
 * REQ-PII-01 우회 경로 없음. 스프링 설정 그대로 게이트웨이를 불러 가짜 LLM이 실제로 받은 요청을 본다.
 * 결함 주입 FI-4(마스킹 호출 누락)를 넣으면 이 테스트가 실패해야 한다.
 */
class PiiMaskingGatewayIntegrationTest : IntegrationTest() {

    @Autowired lateinit var gateway: LlmGateway
    @Autowired lateinit var fake: FakeLlmClient

    private val ctx = LlmCallContext(userId = 1L)

    // 형식만 맞춘 가짜 개인정보
    private val phone = "010-2345-6789"
    private val email = "minsu.park+job@example.co.kr"
    private val rrn = "950505-1234567"
    private val address = "서울특별시 강남구 테헤란로 123"
    private val name = "박민수"
    private val originals = listOf(phone, email, rrn, address, name)

    private val pii = "연락처 $phone, 메일 $email, 주민번호 $rrn, 주소 $address"
    private val competencies = listOf(CompetencyRef("문제 해결", "장애 대응 $pii"), CompetencyRef("협업", "b"))

    @AfterEach
    fun resetFake() = fake.reset()

    private fun sentText(): String = fake.receivedRequests().joinToString("\n") { it.systemPrompt + "\n" + it.userPrompt }

    private fun assertNoOriginalSent() {
        val sent = sentText()
        originals.forEach { sent shouldNotContain it }
        sent shouldContain "[전화번호]"
        sent shouldContain "[이메일]"
        sent shouldContain "[주민번호]"
        sent shouldContain "[주소]"
    }

    @Test
    fun `REQ-PII-01 역량 추출에서 공고 텍스트의 개인정보는 가짜 LLM에 도달하지 않는다`() {
        gateway.execute(CompetencyExtractionTask, CompetencyExtractionInput("백엔드 채용 담당자 $name 이름: $name $pii"), ctx)

        assertNoOriginalSent()
    }

    @Test
    fun `REQ-PII-01 질문 생성에서 공고, 역량 설명, 이력서의 개인정보는 가짜 LLM에 도달하지 않는다`() {
        gateway.execute(
            QuestionGenerationTask,
            QuestionGenerationInput(
                jobPostingText = "공고 문의 $phone",
                competencies = competencies,
                questionCount = 3,
                resumeText = "이름: $name\n$pii\n$name 는 결제 시스템을 개발했습니다",
            ),
            ctx,
        )

        assertNoOriginalSent()
        sentText() shouldContain "[이름]"
    }

    @Test
    fun `REQ-PII-01 꼬리 질문에서 답변의 개인정보는 가짜 LLM에 도달하지 않는다`() {
        gateway.execute(FollowUpQuestionTask, FollowUpQuestionInput("문제 해결", "어려웠던 장애는?", "성명: $name 입니다. $pii"), ctx)

        assertNoOriginalSent()
    }

    @Test
    fun `REQ-PII-01 채점에서 질문과 답변의 개인정보는 가짜 LLM에 도달하지 않는다`() {
        gateway.execute(
            AnswerScoringTask,
            AnswerScoringInput(
                competencies = competencies,
                questions = listOf(ScoringQuestion("문제 해결", "자기소개 해 주세요", "이름: $name 입니다. $pii")),
            ),
            ctx,
        )

        assertNoOriginalSent()
    }

    @Test
    fun `REQ-PII-06 이력서 이름 항목에서 찾은 이름은 같은 요청의 다른 데이터 영역에서도 가려진다`() {
        gateway.execute(
            QuestionGenerationTask,
            QuestionGenerationInput("추천인 $name 님이 소개한 공고", competencies, questionCount = 3, resumeText = "이름: $name"),
            ctx,
        )

        val request = fake.receivedRequests().single()
        request.task shouldBe LlmTaskType.QUESTION_GENERATION
        request.userPrompt shouldNotContain name
        request.userPrompt shouldContain "추천인 [이름] 님이"
    }
}
