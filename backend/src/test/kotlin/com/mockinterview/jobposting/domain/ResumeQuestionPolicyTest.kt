package com.mockinterview.jobposting.domain

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class ResumeQuestionPolicyTest {

    @ParameterizedTest(name = "질문 {0}개면 경험 기반 {1}개")
    @CsvSource("3,2", "4,2", "5,2", "6,3", "7,3", "8,4", "9,4", "10,4")
    fun `REQ-RES-04 경계 이력서 경험 기반 질문은 질문 수의 40% 이상(올림)이다`(count: Int, expected: Int) {
        QuestionSetPolicy.minResumeQuestions(count) shouldBe expected
    }

    @Test
    fun `REQ-RES-04 경계 질문 3개일 때 경험 기반은 2개다`() {
        QuestionSetPolicy.minResumeQuestions(3) shouldBe 2
    }

    @Test
    fun `REQ-RES-04 부족 역량이 있으면 부족 역량 질문은 1개 이상, 없으면 0개다`() {
        QuestionSetPolicy.minGapQuestions(listOf("협업")) shouldBe 1
        QuestionSetPolicy.minGapQuestions(listOf("협업", "기술 깊이")) shouldBe 1
        QuestionSetPolicy.minGapQuestions(emptyList()) shouldBe 0
    }

    @Test
    fun `REQ-RES-04 경험 기반과 부족 역량 질문의 최소 개수 합은 질문 수를 넘지 않는다`() {
        (QuestionSetPolicy.MIN_COUNT..QuestionSetPolicy.MAX_COUNT).forEach { count ->
            (QuestionSetPolicy.minResumeQuestions(count) + QuestionSetPolicy.minGapQuestions(listOf("x")) <= count) shouldBe true
        }
    }
}
