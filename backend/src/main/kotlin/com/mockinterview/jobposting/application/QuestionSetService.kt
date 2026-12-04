package com.mockinterview.jobposting.application

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.auth.application.ownedBy
import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import com.mockinterview.jobposting.domain.AnalysisStatus
import com.mockinterview.jobposting.domain.QuestionSetPolicy
import com.mockinterview.jobposting.infra.JobPostingRepository
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmUnavailableException
import com.mockinterview.llm.application.task.CompetencyRef
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.application.task.QuestionGenerationInput
import com.mockinterview.llm.application.task.QuestionGenerationTask
import com.mockinterview.llm.application.task.QuestionSource
import com.mockinterview.llm.application.task.ResumeForQuestions
import com.mockinterview.llm.domain.LlmErrorType
import org.slf4j.LoggerFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/** 질문 세트의 질문 하나. [competencyId]는 이 공고에서 추출된 역량이다. [source]는 JD, RESUME, GAP 중 하나 */
data class PlannedQuestion(val seq: Int, val competencyId: Long, val competencyName: String, val text: String, val source: String = "JD")

/**
 * 이력서 기반 질문(REQ-RES-04)에 쓸 이력서 정보. 면접 모듈이 이력서 모듈에서 받아 넘긴다.
 *
 * @property maskedText 마스킹된 이력서 본문
 * @property experiences 추출한 경험 ("제목: 설명")
 * @property gapCompetencies 이 공고의 역량 중 이력서에 근거가 없는 역량 이름
 */
data class ResumeQuestionContext(val maskedText: String, val experiences: List<String>, val gapCompetencies: List<String>)

data class QuestionSet(val jobPostingId: Long, val questions: List<PlannedQuestion>)

/**
 * 역량별 질문 세트 생성 (REQ-JD-03, 04). 면접 시작(#9)이 작업 실행기 안에서 부른다. 이 서비스는 동기로 LLM을 기다린다.
 *
 * ```
 * // 면접 모듈: 요청 스레드에서 CurrentUser를 꺼내 작업에 담아 둔다
 * backgroundJobs.submitAfterCommit("interview-questions:$id") {
 *     val set = questionSetService.generateQuestionSet(user, jobPostingId, questionCount)  // LlmUnavailableException이면 FAILED + 환불
 * }
 * ```
 *
 * 책임: 소유권(404), 질문 수 범위(400), 분석 완료 여부(409), 모든 질문의 역량 연결, 세트 안 중복 없음.
 * LLM이 끝내 규칙에 맞는 세트를 주지 못하면 [LlmUnavailableException]을 던진다 (보상은 호출한 쪽).
 * 데모 사용자는 항상 가짜 LLM으로 호출한다 (REQ-AUTH-05).
 */
@Service
class QuestionSetService(
    private val postings: JobPostingRepository,
    private val gateway: LlmGateway,
    private val transactions: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 질문 수 범위(3–10)를 벗어나면 이유, 아니면 null. 면접 시작이 이용권을 차감하기 전에 확인한다 */
    fun countViolation(questionCount: Int): String? = QuestionSetPolicy.countViolation(questionCount)

    /** 질문 수를 정하지 않았을 때의 기본값 (기획서 7장) */
    val defaultQuestionCount: Int get() = QuestionSetPolicy.DEFAULT_COUNT

    private data class CompetencySnapshot(val id: Long, val name: String, val description: String)
    private data class PostingSnapshot(val text: String, val jobRole: String?, val years: Int?, val competencies: List<CompetencySnapshot>)

    fun generateQuestionSet(
        owner: CurrentUser,
        jobPostingId: Long,
        questionCount: Int = QuestionSetPolicy.DEFAULT_COUNT,
        /** 이력서 기반 질문(REQ-RES-04). 있으면 경험 기반 40% 이상(올림)과 부족 역량 질문 1개 이상을 요구한다 */
        resume: ResumeQuestionContext? = null,
        /** 지난 면접에서 약했던 역량 이름, 약한 순서대로 (REQ-GRW-02). 이력서 배분을 채운 남은 자리에 하나씩 넣는다 */
        weakCompetencies: List<String> = emptyList(),
    ): QuestionSet {
        QuestionSetPolicy.countViolation(questionCount)?.let { throw BusinessException(ErrorCode.VALIDATION_FAILED, it) }

        val posting = transactions.execute {
            val p = postings.findByIdOrNull(jobPostingId).ownedBy(owner) { it.userId }
            if (p.analysisStatus != AnalysisStatus.DONE) {
                throw BusinessException(ErrorCode.INVALID_STATE, "역량 분석이 끝난 공고로만 질문을 만들 수 있습니다")
            }
            PostingSnapshot(p.rawText, p.jobRole, p.yearsOfExperience, p.competencies.map { CompetencySnapshot(it.id, it.name, it.description) })
        }!!

        val minResume = if (resume == null) 0 else QuestionSetPolicy.minResumeQuestions(questionCount)
        val minGap = if (resume == null) 0 else QuestionSetPolicy.minGapQuestions(resume.gapCompetencies)
        val weak = QuestionSetPolicy.pickWeakCompetencies(
            weakCompetencies,
            posting.competencies.map { it.name },
            QuestionSetPolicy.weaknessSlots(questionCount, minResume, minGap),
        )

        val output = gateway.execute(
            QuestionGenerationTask,
            QuestionGenerationInput(
                jobPostingText = posting.text,
                competencies = posting.competencies.map { CompetencyRef(it.name, it.description) },
                questionCount = questionCount,
                jobRole = posting.jobRole,
                yearsOfExperience = posting.years,
                resumeText = resume?.maskedText,
                resume = resume?.let {
                    ResumeForQuestions(
                        experiences = it.experiences,
                        gapCompetencies = it.gapCompetencies,
                        minResumeQuestions = QuestionSetPolicy.minResumeQuestions(questionCount),
                        minGapQuestions = QuestionSetPolicy.minGapQuestions(it.gapCompetencies),
                    )
                },
                weakCompetencies = weak,
            ),
            LlmCallContext(userId = owner.id, forceFake = owner.isDemo),
        )

        // 게이트웨이도 검사하지만(작업 정의의 consistencyErrors) 세트의 규칙은 이 모듈이 최종 책임진다
        val byName = posting.competencies.associateBy { it.name }
        val problems = buildList {
            if (output.questions.size != questionCount) add("질문 수 ${output.questions.size} != $questionCount")
            output.questions.filter { it.competency !in byName }.forEach { add("없는 역량: ${it.competency}") }
            QuestionSetPolicy.duplicates(output.questions.map { it.text }).forEach { add("중복 질문: $it") }
            if (resume != null) {
                val resumeCount = output.questions.count { it.source == QuestionSource.RESUME }
                if (resumeCount < QuestionSetPolicy.minResumeQuestions(questionCount)) add("경험 기반 질문 부족: $resumeCount")
                val gaps = output.questions.filter { it.source == QuestionSource.GAP }
                if (gaps.size < QuestionSetPolicy.minGapQuestions(resume.gapCompetencies)) add("부족 역량 질문 부족: ${gaps.size}")
                gaps.filter { it.competency !in resume.gapCompetencies }.forEach { add("부족 역량이 아닌 GAP 질문: ${it.competency}") }
            } else if (output.questions.any { it.source != QuestionSource.JD && it.source != QuestionSource.WEAKNESS }) {
                add("이력서 없이 만든 질문의 출처가 JD나 WEAKNESS가 아님")
            }
            val weakness = output.questions.filter { it.source == QuestionSource.WEAKNESS }
            weak.filter { w -> weakness.none { it.competency == w } }.forEach { add("약한 역량 질문 없음: $it") }
            weakness.filter { it.competency !in weak }.forEach { add("약한 역량이 아닌 WEAKNESS 질문: ${it.competency}") }
        }
        if (problems.isNotEmpty()) {
            log.warn("질문 세트 규칙 위반 postingId={} problems={}", jobPostingId, problems)
            throw LlmUnavailableException(LlmTaskType.QUESTION_GENERATION, LlmErrorType.SCHEMA_INVALID)
        }

        return QuestionSet(
            jobPostingId = jobPostingId,
            questions = output.questions.mapIndexed { i, q ->
                val competency = byName.getValue(q.competency)
                PlannedQuestion(seq = i + 1, competencyId = competency.id, competencyName = competency.name, text = q.text, source = q.source.name)
            },
        )
    }
}
