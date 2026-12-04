package com.mockinterview.analysis

import com.mockinterview.analysis.domain.AnswerAnalyzer
import com.mockinterview.evaluation.EvaluationSupport.finishInterview
import com.mockinterview.evaluation.EvaluationSupport.reportJson
import com.mockinterview.interview.InterviewSupport.interview
import com.mockinterview.interview.InterviewSupport.startedInterview
import com.mockinterview.interview.InterviewSupport.submitAnswer
import com.mockinterview.support.IntegrationTest
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

/** 답변 분석 지표의 저장과 리포트 표시 (REQ-ANA-01~05, REQ-EVAL-04) */
class AnswerMetricsIntegrationTest : IntegrationTest() {

    private val answer = "음, 당시 주문 서비스가 느린 상황이었습니다. 제가 맡은 목표는 응답 시간 단축이었고 사실 캐시를 도입했습니다. " +
        "그 결과 응답 시간을 40% 줄이고 3명이 쓰던 수동 작업을 없앴습니다. 연락처 010-1234-5678"

    @org.springframework.beans.factory.annotation.Autowired
    lateinit var fake: com.mockinterview.llm.infra.fake.FakeLlmClient

    /** 가짜 LLM의 요청 기록은 테스트 클래스끼리 공유되므로 끝날 때 비운다 */
    @org.junit.jupiter.api.AfterEach
    fun resetFake() = fake.reset()

    private fun metricsRows() = jdbc.queryForObject("SELECT COUNT(*) FROM answer_metrics", Int::class.java)!!

    @Test
    fun `REQ-ANA-01 REQ-ANA-02 REQ-ANA-03 REQ-ANA-04 답변을 저장할 때 마스킹본으로 지표를 계산해 함께 저장한다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        mockMvc.submitAnswer(session, id, q1, text = answer).status shouldBe 202

        val masked = jdbc.queryForObject("SELECT text_masked FROM answers WHERE question_id = ?", String::class.java, q1)!!
        val expected = AnswerAnalyzer.analyze(masked)
        val row = jdbc.queryForMap(
            "SELECT m.char_count, m.sentence_count, m.length_status, m.numeric_count, m.filler_counts::text AS fillers, m.star::text AS star " +
                "FROM answer_metrics m JOIN answers a ON a.id = m.answer_id WHERE a.question_id = ?",
            q1,
        )
        row["char_count"] shouldBe expected.charCount
        row["sentence_count"] shouldBe expected.sentenceCount
        row["length_status"] shouldBe "SHORT"
        row["numeric_count"] shouldBe 2
        row["fillers"] shouldBe """{"음": 1, "사실": 1}"""
        row["star"] shouldBe """{"missing": [], "present": ["SITUATION", "TASK", "ACTION", "RESULT"]}"""
    }

    @Test
    fun `REQ-ANA-01 건너뛴 답변은 지표를 저장하지 않는다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        val q1 = mockMvc.interview(session, id)["currentQuestion"]["id"].longValue()

        mockMvc.submitAnswer(session, id, q1, text = "  ").status shouldBe 202

        metricsRows() shouldBe 0
    }

    @Test
    fun `REQ-ANA-03 REQ-EVAL-04 리포트에 질문별 지표, STAR 누락 안내, 전체 요약을 보여 준다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id, answerMain = { it == 1 }, followUpAnswer = "음 그러니까 제가 설계를 맡았습니다")

        val report = mockMvc.reportJson(session, id)

        val q1 = report["questions"][0]
        q1["metrics"]["lengthStatus"].stringValue() shouldBe "SHORT"
        q1["metrics"]["starMissing"].strings() shouldBe missingOf(q1Text())
        q1["followUps"][0]["metrics"]["fillerCounts"]["그러니까"].intValue() shouldBe 1
        report["questions"][1]["metrics"].isNull shouldBe true // 건너뛴 질문
        val summary = report["answerMetrics"]
        summary["answerCount"].intValue() shouldBe 3 // 1번 본 질문과 꼬리 질문 2개
        summary["fillerCounts"]["음"].intValue() shouldBe 2
        summary["recommendedMinLength"].intValue() shouldBe 300
        summary["recommendedMaxLength"].intValue() shouldBe 1200
    }

    @Test
    fun `REQ-ANA-05 지표가 없는 기존 답변은 리포트를 볼 때 계산하고 저장하지 않으며, 저장했을 때와 같은 값이다`() {
        val (session, _, id) = mockMvc.startedInterview(questionCount = 3)
        mockMvc.finishInterview(session, id, answerMain = { it == 1 })
        val stored = mockMvc.reportJson(session, id)
        jdbc.update("DELETE FROM answer_metrics") // 이 기능 전에 저장된 답변과 같은 상태

        val computed = mockMvc.reportJson(session, id)

        computed["answerMetrics"] shouldBe stored["answerMetrics"]
        computed["questions"][0]["metrics"] shouldBe stored["questions"][0]["metrics"]
        metricsRows() shouldBe 0
    }

    @Test
    fun `REQ-ANA-05 답변 분석은 LLM 모듈을 쓰지 않는다`() {
        val classes = ClassFileImporter().withImportOption(ImportOption.DoNotIncludeTests()).importPackages("com.mockinterview.analysis")
        noClasses().should().dependOnClassesThat().resideInAPackage("com.mockinterview.llm..").check(classes)
    }

    private fun q1Text() = jdbc.queryForObject(
        "SELECT a.text_masked FROM answers a JOIN questions q ON q.id = a.question_id WHERE q.seq = 1 AND q.follow_up_index = 0",
        String::class.java,
    )!!

    private fun missingOf(text: String) = AnswerAnalyzer.analyze(text).star.missing.map { it.label }

    /** 문자열 배열. Jackson 3의 JsonNode.map은 컬렉션 map이 아니다 */
    private fun tools.jackson.databind.JsonNode.strings(): List<String> = (0 until size()).map { get(it).stringValue() }
}
