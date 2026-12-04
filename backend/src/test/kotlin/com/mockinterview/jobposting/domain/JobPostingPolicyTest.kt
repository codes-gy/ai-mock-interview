package com.mockinterview.jobposting.domain

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Instant

class JobPostingPolicyTest {

    private fun text(length: Int) = "가".repeat(length)

    @Test
    fun `REQ-JD-01 공고 본문은 49자면 거부하고 50자면 허용한다`() {
        JobPostingPolicy.textViolation(text(49)).shouldNotBeNull()
        JobPostingPolicy.textViolation(text(50)).shouldBeNull()
    }

    @Test
    fun `REQ-JD-01 공고 본문은 10,000자면 허용하고 10,001자면 거부한다`() {
        JobPostingPolicy.textViolation(text(10_000)).shouldBeNull()
        JobPostingPolicy.textViolation(text(10_001)).shouldNotBeNull()
    }

    @Test
    fun `REQ-JD-01 공백만 있는 본문은 거부한다`() {
        JobPostingPolicy.textViolation("   \n\t  ".repeat(20)) shouldBe JobPostingPolicy.BLANK_MESSAGE
    }

    @Test
    fun `REQ-JD-01 길이는 앞뒤 공백을 뺀 글자 수로 센다`() {
        JobPostingPolicy.normalize("  ${text(50)}\n") shouldBe text(50)
        JobPostingPolicy.textViolation("     ${text(49)}     ").shouldNotBeNull()
    }

    @Test
    fun `REQ-JD-01 보조 평면 문자(한자 확장 B)도 한 글자로 센다`() {
        JobPostingPolicy.textViolation("𠀀".repeat(50)).shouldBeNull()
        JobPostingPolicy.textViolation("𠀀".repeat(10_001)).shouldNotBeNull()
        JobPostingPolicy.textViolation("𠀀".repeat(5_001)).shouldBeNull() // UTF-16으로는 10,002
    }

    @Test
    fun `REQ-JD-04 직무는 50자까지, 연차는 0–50년만 허용한다`() {
        JobPostingPolicy.jobRoleViolation(null).shouldBeNull()
        JobPostingPolicy.jobRoleViolation("가".repeat(50)).shouldBeNull()
        JobPostingPolicy.jobRoleViolation("가".repeat(51)).shouldNotBeNull()
        JobPostingPolicy.yearsViolation(null).shouldBeNull()
        JobPostingPolicy.yearsViolation(0).shouldBeNull()
        JobPostingPolicy.yearsViolation(50).shouldBeNull()
        JobPostingPolicy.yearsViolation(-1).shouldNotBeNull()
        JobPostingPolicy.yearsViolation(51).shouldNotBeNull()
    }
}

class JobPostingTest {

    private val t0 = Instant.parse("2026-12-05T00:00:00Z")
    private fun posting() = JobPosting(userId = 1, rawText = "가".repeat(50), jobRole = null, yearsOfExperience = null, now = t0)
    private val competencies = listOf(NewCompetency("문제 해결", "설명", 60), NewCompetency("협업", "설명", 40))

    @Test
    fun `REQ-JD-02 새 공고는 분석 대기 상태이고 분석이 끝나면 역량이 순서대로 저장된다`() {
        val posting = posting()
        posting.analysisStatus shouldBe AnalysisStatus.PENDING
        posting.analysisRequestedAt shouldBe t0

        posting.completeAnalysis(competencies, t0.plusSeconds(3)) shouldBe true

        posting.analysisStatus shouldBe AnalysisStatus.DONE
        posting.analyzedAt shouldBe t0.plusSeconds(3)
        posting.competencies.map { it.name } shouldBe listOf("문제 해결", "협업")
        posting.competencies.map { it.seq } shouldBe listOf(1, 2)
    }

    @Test
    fun `REQ-JD-02 이미 실패 처리된 분석의 늦은 결과는 버린다`() {
        val posting = posting()
        posting.failAnalysis(t0.plusSeconds(1)) shouldBe true

        posting.completeAnalysis(competencies, t0.plusSeconds(2)) shouldBe false
        posting.failAnalysis(t0.plusSeconds(3)) shouldBe false

        posting.analysisStatus shouldBe AnalysisStatus.FAILED
        posting.competencies shouldBe emptyList()
    }

    @Test
    fun `REQ-JD-02 실패한 분석만 다시 요청할 수 있고 다시 요청하면 대기 상태가 된다`() {
        val posting = posting()
        posting.restartAnalysis(t0.plusSeconds(1)) shouldBe false // 대기 중에는 불가

        posting.failAnalysis(t0.plusSeconds(1))
        posting.restartAnalysis(t0.plusSeconds(10)) shouldBe true

        posting.analysisStatus shouldBe AnalysisStatus.PENDING
        posting.analysisRequestedAt shouldBe t0.plusSeconds(10)
        posting.analyzedAt.shouldBeNull()

        posting.completeAnalysis(competencies, t0.plusSeconds(11))
        posting.restartAnalysis(t0.plusSeconds(12)) shouldBe false // 완료 후에도 불가
    }
}

class QuestionSetPolicyTest {

    @Test
    fun `REQ-JD-03 질문 수는 2개면 거부, 3개와 10개는 허용, 11개는 거부한다`() {
        QuestionSetPolicy.countViolation(2).shouldNotBeNull()
        QuestionSetPolicy.countViolation(3).shouldBeNull()
        QuestionSetPolicy.countViolation(10).shouldBeNull()
        QuestionSetPolicy.countViolation(11).shouldNotBeNull()
        QuestionSetPolicy.DEFAULT_COUNT shouldBe 5
    }

    @Test
    fun `REQ-JD-03 공백과 대소문자만 다른 질문은 같은 질문으로 본다`() {
        QuestionSetPolicy.duplicates(listOf("Kafka를  써 본 경험은?", "kafka를 써 본 경험은? ", "다른 질문")) shouldBe
            listOf("kafka를 써 본 경험은?")
        QuestionSetPolicy.duplicates(listOf("질문 하나", "질문 둘")) shouldBe emptyList()
    }
}

/** 약한 역량 질문 배분 (REQ-GRW-02와 REQ-RES-04의 우선순위) */
class WeaknessAllocationTest {
    @org.junit.jupiter.api.Test
    fun `REQ-GRW-02 이력서가 없으면 질문 수만큼 약한 역량을 넣을 수 있다`() {
        QuestionSetPolicy.weaknessSlots(count = 5, minResume = 0, minGap = 0) shouldBe 5
    }

    @org.junit.jupiter.api.Test
    fun `REQ-GRW-02 REQ-RES-04 이력서 배분(경험 40% 이상, 부족 역량 1개 이상)을 먼저 채우고 남은 자리에 약한 역량을 넣는다`() {
        // 5개: 경험 2(40% 올림), 부족 역량 1, 남은 2
        QuestionSetPolicy.weaknessSlots(5, QuestionSetPolicy.minResumeQuestions(5), 1) shouldBe 2
        // 3개: 경험 2, 부족 역량 1, 남은 0 (약한 역량 질문 없음)
        QuestionSetPolicy.weaknessSlots(3, QuestionSetPolicy.minResumeQuestions(3), 1) shouldBe 0
    }

    @org.junit.jupiter.api.Test
    fun `REQ-GRW-02 넣을 약한 역량은 지금 공고에 있는 것만, 약한 순서대로, 남은 자리만큼이다`() {
        val weakest = listOf("문제 해결", "없는 역량", "협업과  소통", "기술 깊이")
        val posting = listOf("기술 깊이", "협업과 소통", "문제 해결", "주도성")

        QuestionSetPolicy.pickWeakCompetencies(weakest, posting, 2) shouldBe listOf("문제 해결", "협업과 소통")
        QuestionSetPolicy.pickWeakCompetencies(weakest, posting, 0) shouldBe emptyList<String>()
        QuestionSetPolicy.pickWeakCompetencies(weakest, posting, 10) shouldBe listOf("문제 해결", "협업과 소통", "기술 깊이")
    }
}
