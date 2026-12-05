package com.mockinterview.llm.application.task

import com.mockinterview.llm.domain.OutputSchema
import com.mockinterview.llm.domain.OutputSchema.Arr
import com.mockinterview.llm.domain.OutputSchema.Int32
import com.mockinterview.llm.domain.OutputSchema.Obj
import com.mockinterview.llm.domain.OutputSchema.Str
import com.mockinterview.llm.domain.PlainTextRules
import tools.jackson.databind.JsonNode

/*
 * 작업별 입력, 출력 타입과 정의. 다른 모듈은 이 타입으로 LlmGateway를 호출한다.
 *   gateway.execute(CompetencyExtractionTask, CompetencyExtractionInput(...), context)
 */

// ───────────────────────── 역량 추출 (REQ-JD-02) ─────────────────────────

data class CompetencyExtractionInput(
    val jobPostingText: String,
    val jobRole: String? = null,
    val yearsOfExperience: Int? = null,
)

data class ExtractedCompetency(val name: String, val description: String, val weight: Int)

data class CompetencyExtractionOutput(val competencies: List<ExtractedCompetency>)

object CompetencyExtractionTask : LlmTask<CompetencyExtractionInput, CompetencyExtractionOutput> {
    const val MIN_COMPETENCIES = 3
    const val MAX_COMPETENCIES = 8

    override val type = LlmTaskType.COMPETENCY_EXTRACTION
    override val promptVersion = "v2"
    override val instructions = """
        작업: 채용 공고(<data name="job_posting">)에서 면접으로 확인할 요구 역량을 $MIN_COMPETENCIES–${MAX_COMPETENCIES}개 추출한다.
        - name: 역량 이름 (짧은 명사구, 서로 겹치지 않게)
        - description: 이 공고에서 그 역량이 무엇을 뜻하는지와 1–5점 채점 기준의 핵심
        - weight: 공고에서의 중요도 0–100 정수
        jobRole, yearsOfExperience 매개변수가 있으면 그 수준에 맞춘다.
    """.trimIndent()

    override val outputSchema = Obj(
        mapOf(
            "competencies" to Arr(
                items = Obj(
                    mapOf(
                        "name" to Str(maxLength = 50, description = "역량 이름"),
                        "description" to Str(maxLength = 500, description = "역량 설명과 채점 기준"),
                        "weight" to Int32(0, 100, description = "중요도"),
                    ),
                ),
                minItems = MIN_COMPETENCIES,
                maxItems = MAX_COMPETENCIES,
            ),
        ),
    )

    override fun userData(input: CompetencyExtractionInput) =
        listOf(LlmDataSegment("job_posting", input.jobPostingText))

    override fun parameters(input: CompetencyExtractionInput) = mapOf(
        "jobRole" to input.jobRole,
        "yearsOfExperience" to input.yearsOfExperience,
    )

    override fun consistencyErrors(input: CompetencyExtractionInput, output: CompetencyExtractionOutput) =
        duplicates(output.competencies.map { it.name }, "역량 이름")

    override fun withPlainText(output: CompetencyExtractionOutput) = CompetencyExtractionOutput(
        output.competencies.map { it.copy(name = plain(it.name), description = plain(it.description)) },
    )

    override fun toOutput(json: JsonNode) = CompetencyExtractionOutput(
        json.items("competencies").map {
            ExtractedCompetency(it.get("name").stringValue().trim(), it.get("description").stringValue().trim(), it.get("weight").intValue())
        },
    )
}

// ───────────────────────── 질문 세트 생성 (REQ-JD-03, 04) ─────────────────────────

data class CompetencyRef(val name: String, val description: String)

/**
 * 이력서 기반 질문 배분 (REQ-RES-04). 최소 개수는 질문 세트 모듈이 정책(40% 올림, 부족 역량 1개 이상)으로 계산해 넘긴다.
 *
 * @property experiences 마스킹된 이력서에서 추출한 경험 ("제목: 설명")
 * @property gapCompetencies 이력서에 근거가 없는 공고 역량 이름 (REQ-RES-03)
 */
data class ResumeForQuestions(
    val experiences: List<String>,
    val gapCompetencies: List<String>,
    val minResumeQuestions: Int,
    val minGapQuestions: Int,
)

data class QuestionGenerationInput(
    val jobPostingText: String,
    val competencies: List<CompetencyRef>,
    val questionCount: Int,
    val jobRole: String? = null,
    val yearsOfExperience: Int? = null,
    /** 이력서 본문. 없으면 공고만으로 만든다. */
    val resumeText: String? = null,
    /** 이력서 경험과 부족 역량에 따른 질문 배분. 없으면 모든 질문이 공고 기반(JD)이다 */
    val resume: ResumeForQuestions? = null,
    /**
     * 지난 면접에서 약했던 역량 (REQ-GRW-02). 역량마다 WEAKNESS 질문을 하나씩 넣는다. 이름은 [competencies] 중 하나다.
     * 이력서 배분을 채우고 남은 자리 수만큼만 넘어온다
     */
    val weakCompetencies: List<String> = emptyList(),
)

/** 질문의 출처. 면접 질문 저장(`questions.source`)에 그대로 쓴다 */
enum class QuestionSource {
    /** 공고 요구 역량 */
    JD,

    /** 이력서의 경험 */
    RESUME,

    /** 이력서에 근거가 없는 공고 역량(부족 역량) */
    GAP,

    /** 지난 면접에서 약했던 역량 (REQ-GRW-02) */
    WEAKNESS,
}

data class GeneratedQuestion(val competency: String, val text: String, val source: QuestionSource = QuestionSource.JD)

data class QuestionGenerationOutput(val questions: List<GeneratedQuestion>)

object QuestionGenerationTask : LlmTask<QuestionGenerationInput, QuestionGenerationOutput> {
    /** 기획서 7장 면접 질문 수 범위의 상한. 실제 요청 수는 입력의 questionCount로 강제한다. */
    private const val MAX_QUESTIONS = 10

    override val type = LlmTaskType.QUESTION_GENERATION
    override val promptVersion = "v4"
    override val instructions = """
        작업: 채용 공고와 역량 목록을 바탕으로 면접 질문을 정확히 questionCount 매개변수만큼 만든다.
        - competency: 반드시 competencies 매개변수에 있는 이름 중 하나를 그대로 쓴다
        - text: 지원자에게 던질 질문 한 문장. 같은 질문을 반복하지 않는다
        - source: 질문의 출처. JD(공고 역량), RESUME(이력서 경험), GAP(이력서에 근거가 없는 역량), WEAKNESS(지난 면접에서 약했던 역량)
        weakCompetencies 매개변수가 있으면 그 역량마다 source가 WEAKNESS인 질문을 하나씩 만든다(그 외에는 WEAKNESS를 쓰지 않는다).
        이력서가 없으면 WEAKNESS가 아닌 질문의 source는 JD다.
        이력서가 있으면 <data name="experiences">의 경험을 직접 묻는 RESUME 질문을 minResumeQuestions개 이상,
        gapCompetencies 매개변수의 역량을 묻는 GAP 질문을 minGapQuestions개 이상 만든다(GAP의 competency는 gapCompetencies 중 하나).
        직무와 연차 수준에 맞춘다.
    """.trimIndent()

    override val outputSchema = Obj(
        mapOf(
            "questions" to Arr(
                items = Obj(
                    mapOf(
                        "competency" to Str(maxLength = 50, description = "연결된 역량 이름"),
                        "text" to Str(minLength = 5, maxLength = 500, description = "질문"),
                        "source" to OutputSchema.Enum(QuestionSource.entries.map { it.name }, description = "질문 출처"),
                    ),
                    // 이력서가 없으면 출처는 JD뿐이라 생략할 수 있다. 이력서가 있으면 배분 검사(consistencyErrors)가 출처를 요구한다
                    optional = setOf("source"),
                ),
                minItems = 1,
                maxItems = MAX_QUESTIONS,
            ),
        ),
    )

    override fun userData(input: QuestionGenerationInput) = buildList {
        add(LlmDataSegment("job_posting", input.jobPostingText))
        add(LlmDataSegment("competencies", input.competencies.joinToString("\n") { "- ${it.name}: ${it.description}" }))
        input.resumeText?.let { add(LlmDataSegment("resume", it)) }
        input.resume?.let { r -> add(LlmDataSegment("experiences", r.experiences.joinToString("\n") { "- $it" })) }
    }

    override fun parameters(input: QuestionGenerationInput) = buildMap {
        put("questionCount", input.questionCount)
        put("competencies", input.competencies.map { it.name })
        put("jobRole", input.jobRole)
        put("yearsOfExperience", input.yearsOfExperience)
        if (input.weakCompetencies.isNotEmpty()) put("weakCompetencies", input.weakCompetencies)
        input.resume?.let {
            put("minResumeQuestions", it.minResumeQuestions)
            put("minGapQuestions", it.minGapQuestions)
            put("gapCompetencies", it.gapCompetencies)
        }
    }

    override fun consistencyErrors(input: QuestionGenerationInput, output: QuestionGenerationOutput): List<String> {
        val errors = mutableListOf<String>()
        if (output.questions.size != input.questionCount) {
            errors += "질문 수 ${output.questions.size}개가 요청한 ${input.questionCount}개와 다릅니다"
        }
        val known = input.competencies.map { it.name }.toSet()
        output.questions.filter { it.competency !in known }
            .forEach { errors += "없는 역량을 참조했습니다: ${it.competency}" }
        errors += duplicates(output.questions.map { it.text }, "질문")

        val bySource = output.questions.groupBy { it.source }
        val weakness = bySource[QuestionSource.WEAKNESS].orEmpty()
        input.weakCompetencies.filter { w -> weakness.none { it.competency == w } }
            .forEach { errors += "약한 역량 질문이 없습니다: $it" }
        weakness.filter { it.competency !in input.weakCompetencies }
            .forEach { errors += "약한 역량이 아닌 역량을 WEAKNESS로 물었습니다: ${it.competency}" }
        val resume = input.resume
        if (resume == null) {
            if (output.questions.any { it.source != QuestionSource.JD && it.source != QuestionSource.WEAKNESS }) {
                errors += "이력서 없이 만든 질문은 JD나 WEAKNESS여야 합니다"
            }
        } else {
            val resumeCount = bySource[QuestionSource.RESUME].orEmpty().size
            val gapQuestions = bySource[QuestionSource.GAP].orEmpty()
            if (resumeCount < resume.minResumeQuestions) {
                errors += "이력서 경험 기반 질문 ${resumeCount}개가 최소 ${resume.minResumeQuestions}개보다 적습니다"
            }
            if (gapQuestions.size < resume.minGapQuestions) {
                errors += "부족 역량 질문 ${gapQuestions.size}개가 최소 ${resume.minGapQuestions}개보다 적습니다"
            }
            gapQuestions.filter { it.competency !in resume.gapCompetencies }
                .forEach { errors += "부족 역량이 아닌 역량을 GAP으로 물었습니다: ${it.competency}" }
        }
        return errors
    }

    /** competency는 입력 역량 이름과 맞춰 보는 참조라 그대로 둔다 */
    override fun withPlainText(output: QuestionGenerationOutput) =
        QuestionGenerationOutput(output.questions.map { it.copy(text = plain(it.text)) })

    override fun toOutput(json: JsonNode) = QuestionGenerationOutput(
        json.items("questions").map {
            GeneratedQuestion(
                it.get("competency").stringValue().trim(),
                it.get("text").stringValue().trim(),
                it.get("source")?.stringValue()?.let(QuestionSource::valueOf) ?: QuestionSource.JD,
            )
        },
    )
}

// ───────────────────────── 경험 추출 (REQ-RES-02) ─────────────────────────

data class ExperienceExtractionInput(val resumeText: String)

data class ExtractedExperience(val title: String, val description: String)

data class ExperienceExtractionOutput(val experiences: List<ExtractedExperience>)

object ExperienceExtractionTask : LlmTask<ExperienceExtractionInput, ExperienceExtractionOutput> {
    const val MAX_EXPERIENCES = 15

    override val type = LlmTaskType.EXPERIENCE_EXTRACTION
    override val promptVersion = "v2"
    override val instructions = """
        작업: 이력서(<data name="resume">)에서 면접에서 물어볼 만한 프로젝트와 경험을 최대 ${MAX_EXPERIENCES}개 추출한다.
        경험이 하나도 없으면 빈 목록을 돌려준다.
        - title: 프로젝트나 경험의 짧은 이름
        - description: 맡은 역할, 쓴 기술, 결과를 한두 문장으로
        이력서에 없는 내용을 지어내지 않는다. 가려진 개인정보([이름] 등)는 그대로 둔다.
    """.trimIndent()

    override val outputSchema = Obj(
        mapOf(
            "experiences" to Arr(
                items = Obj(
                    mapOf(
                        "title" to Str(maxLength = 100, description = "경험 이름"),
                        "description" to Str(maxLength = 500, description = "역할, 기술, 결과"),
                    ),
                ),
                // 경험이 없는 이력서도 실패가 아니라 완료다 (경험 0개면 면접은 공고 기반 질문으로 진행)
                minItems = 0,
                maxItems = MAX_EXPERIENCES,
            ),
        ),
    )

    override fun userData(input: ExperienceExtractionInput) = listOf(LlmDataSegment("resume", input.resumeText))

    override fun consistencyErrors(input: ExperienceExtractionInput, output: ExperienceExtractionOutput) =
        duplicates(output.experiences.map { it.title }, "경험")

    override fun withPlainText(output: ExperienceExtractionOutput) = ExperienceExtractionOutput(
        output.experiences.map { it.copy(title = plain(it.title), description = plain(it.description)) },
    )

    override fun toOutput(json: JsonNode) = ExperienceExtractionOutput(
        json.items("experiences").map { ExtractedExperience(it.get("title").stringValue().trim(), it.get("description").stringValue().trim()) },
    )
}

// ───────────────────────── 부족 역량 분석 (REQ-RES-03) ─────────────────────────

data class GapAnalysisInput(
    val competencies: List<CompetencyRef>,
    /** 이력서에서 추출한 경험 ("제목: 설명") */
    val experiences: List<String>,
)

/** 역량 하나에 대한 판단. [evidence]는 근거가 된 이력서 경험(근거가 없으면 빈 문자열) */
data class CompetencyEvidence(val competency: String, val hasEvidence: Boolean, val evidence: String)

data class GapAnalysisOutput(val evidence: List<CompetencyEvidence>)

object GapAnalysisTask : LlmTask<GapAnalysisInput, GapAnalysisOutput> {
    private const val MAX_COMPETENCIES = 8

    override val type = LlmTaskType.GAP_ANALYSIS
    override val promptVersion = "v2"
    override val instructions = """
        작업: 공고의 역량(<data name="competencies">)마다 이력서 경험(<data name="experiences">)에 근거가 있는지 판단한다.
        - competency: 역량 이름을 그대로, 모든 역량을 한 번씩
        - hasEvidence: 그 역량을 보여 주는 경험이 있으면 true
        - evidence: 근거가 된 경험을 한 문장으로. 근거가 없으면 빈 문자열
    """.trimIndent()

    override val outputSchema = Obj(
        mapOf(
            "evidence" to Arr(
                items = Obj(
                    mapOf(
                        "competency" to Str(maxLength = 50, description = "역량 이름"),
                        "hasEvidence" to OutputSchema.Bool(description = "이력서에 근거가 있는가"),
                        "evidence" to Str(minLength = 0, maxLength = 300, description = "근거 경험, 없으면 빈 문자열"),
                    ),
                ),
                minItems = 1,
                maxItems = MAX_COMPETENCIES,
            ),
        ),
    )

    override fun userData(input: GapAnalysisInput) = listOf(
        LlmDataSegment("competencies", input.competencies.joinToString("\n") { "- ${it.name}: ${it.description}" }),
        LlmDataSegment("experiences", input.experiences.joinToString("\n") { "- $it" }),
    )

    override fun parameters(input: GapAnalysisInput) = mapOf("competencies" to input.competencies.map { it.name })

    override fun consistencyErrors(input: GapAnalysisInput, output: GapAnalysisOutput): List<String> {
        val errors = mutableListOf<String>()
        val expected = input.competencies.map { it.name }
        val actual = output.evidence.map { it.competency }
        if (actual.size != actual.toSet().size) errors += "같은 역량을 두 번 판단했습니다"
        if (actual.toSet() != expected.toSet()) errors += "판단한 역량 $actual 가 공고 역량 $expected 와 다릅니다"
        output.evidence.filter { it.hasEvidence && it.evidence.isBlank() }
            .forEach { errors += "근거가 있다고 했지만 근거 문장이 없습니다: ${it.competency}" }
        return errors
    }

    /** competency는 입력 역량 이름과 맞춰 보는 참조라 그대로 둔다 */
    override fun withPlainText(output: GapAnalysisOutput) =
        GapAnalysisOutput(output.evidence.map { it.copy(evidence = plain(it.evidence)) })

    override fun toOutput(json: JsonNode) = GapAnalysisOutput(
        json.items("evidence").map {
            CompetencyEvidence(it.get("competency").stringValue().trim(), it.get("hasEvidence").booleanValue(), it.get("evidence").stringValue().trim())
        },
    )
}

// ───────────────────────── 꼬리 질문 (REQ-ITV-03) ─────────────────────────

data class FollowUpQuestionInput(
    val competency: String,
    val question: String,
    val answer: String,
)

data class FollowUpQuestionOutput(val question: String)

object FollowUpQuestionTask : LlmTask<FollowUpQuestionInput, FollowUpQuestionOutput> {
    override val type = LlmTaskType.FOLLOW_UP_QUESTION
    override val promptVersion = "v2"
    override val instructions = """
        작업: 면접 질문(<data name="question">)과 지원자의 답변(<data name="answer">)을 보고,
        competency 매개변수의 역량을 더 깊이 확인할 꼬리 질문 한 문장을 만든다.
        답변에서 구체적인 근거가 부족한 부분(역할, 수치, 결과)을 파고든다.
    """.trimIndent()

    override val outputSchema = Obj(mapOf("question" to Str(minLength = 5, maxLength = 500, description = "꼬리 질문")))

    override fun userData(input: FollowUpQuestionInput) = listOf(
        LlmDataSegment("question", input.question),
        LlmDataSegment("answer", input.answer),
    )

    override fun parameters(input: FollowUpQuestionInput) = mapOf("competency" to input.competency)

    override fun withPlainText(output: FollowUpQuestionOutput) = FollowUpQuestionOutput(plain(output.question))

    override fun toOutput(json: JsonNode) = FollowUpQuestionOutput(json.get("question").stringValue().trim())
}

// ───────────────────────── 채점 (REQ-EVAL-01, 04) ─────────────────────────

data class ScoringQuestion(val competency: String, val question: String, val answer: String)

data class AnswerScoringInput(
    val competencies: List<CompetencyRef>,
    /** 채점할 질문과 답변. 순서대로 1번부터 번호가 붙는다. 건너뛴 질문은 호출하는 쪽에서 1점 처리하고 넣지 않는다 (REQ-EVAL-02). */
    val questions: List<ScoringQuestion>,
)

data class QuestionScore(
    val questionNumber: Int,
    val score: Int,
    val rationale: String,
    val feedback: String,
    val improvedAnswer: String,
)

data class AnswerScoringOutput(
    val scores: List<QuestionScore>,
    val strengths: List<String>,
    val weaknesses: List<String>,
)

object AnswerScoringTask : LlmTask<AnswerScoringInput, AnswerScoringOutput> {
    const val MIN_SCORE = 1
    const val MAX_SCORE = 5
    private const val MAX_HIGHLIGHTS = 3
    private const val MAX_QUESTIONS = 40

    override val type = LlmTaskType.ANSWER_SCORING
    override val promptVersion = "v2"
    override val instructions = """
        작업: 각 질문의 답변을 연결된 역량의 기준(<data name="competencies">)에 따라 채점한다.
        - questionNumber: <data name="qa_N">의 N
        - score: $MIN_SCORE–$MAX_SCORE 정수. 근거 없이 높은 점수를 주지 않는다
        - rationale: 점수의 근거가 된 답변 속 사실
        - feedback: 개선할 점
        - improvedAnswer: 같은 경험으로 더 나은 답변 예시
        - strengths, weaknesses: 면접 전체의 강점과 약점 각각 최대 ${MAX_HIGHLIGHTS}개
        모든 질문을 빠짐없이 한 번씩 채점한다.
    """.trimIndent()

    override val outputSchema = Obj(
        mapOf(
            "scores" to Arr(
                items = Obj(
                    mapOf(
                        "questionNumber" to Int32(1, MAX_QUESTIONS, description = "질문 번호"),
                        "score" to Int32(MIN_SCORE, MAX_SCORE, description = "점수"),
                        "rationale" to Str(maxLength = 1000, description = "근거"),
                        "feedback" to Str(maxLength = 1000, description = "피드백"),
                        "improvedAnswer" to Str(maxLength = 2000, description = "개선 답안 예시"),
                    ),
                ),
                minItems = 1,
                maxItems = MAX_QUESTIONS,
            ),
            "strengths" to Arr(Str(maxLength = 300), minItems = 0, maxItems = MAX_HIGHLIGHTS),
            "weaknesses" to Arr(Str(maxLength = 300), minItems = 0, maxItems = MAX_HIGHLIGHTS),
        ),
    )

    override fun userData(input: AnswerScoringInput) = buildList {
        add(LlmDataSegment("competencies", input.competencies.joinToString("\n") { "- ${it.name}: ${it.description}" }))
        input.questions.forEachIndexed { i, q ->
            add(LlmDataSegment("qa_${i + 1}", "역량: ${q.competency}\n질문: ${q.question}\n답변: ${q.answer}"))
        }
    }

    override fun parameters(input: AnswerScoringInput) = mapOf(
        "questionCount" to input.questions.size,
        "competencies" to input.competencies.map { it.name },
    )

    override fun consistencyErrors(input: AnswerScoringInput, output: AnswerScoringOutput): List<String> {
        val expected = (1..input.questions.size).toSet()
        val actual = output.scores.map { it.questionNumber }
        val errors = mutableListOf<String>()
        if (actual.toSet() != expected || actual.size != expected.size) {
            errors += "채점한 질문 번호 $actual 가 1..${input.questions.size}와 일치하지 않습니다"
        }
        return errors
    }

    override fun withPlainText(output: AnswerScoringOutput) = AnswerScoringOutput(
        scores = output.scores.map {
            it.copy(rationale = plain(it.rationale), feedback = plain(it.feedback), improvedAnswer = plain(it.improvedAnswer))
        },
        strengths = output.strengths.map(::plain),
        weaknesses = output.weaknesses.map(::plain),
    )

    override fun toOutput(json: JsonNode) = AnswerScoringOutput(
        scores = json.items("scores").map {
            QuestionScore(
                questionNumber = it.get("questionNumber").intValue(),
                score = it.get("score").intValue(),
                rationale = it.get("rationale").stringValue().trim(),
                feedback = it.get("feedback").stringValue().trim(),
                improvedAnswer = it.get("improvedAnswer").stringValue().trim(),
            )
        },
        strengths = json.items("strengths").map { it.stringValue().trim() },
        weaknesses = json.items("weaknesses").map { it.stringValue().trim() },
    )
}

/**
 * 중복 항목을 찾는다. 앞뒤 공백, 연속 공백, 줄바꿈, 탭, 대소문자 차이만 있으면 같은 항목으로 본다 (REQ-JD-03, Issue #35).
 * 띄어쓰기 위치가 다른 것("코드 리뷰"와 "코드리뷰")은 다른 항목으로 본다.
 */
private fun duplicates(values: List<String>, label: String): List<String> =
    values.groupBy { duplicateKey(it) }.filterValues { it.size > 1 }.keys.map { "$label 중복: $it" }

private val WHITESPACE_RUN = Regex("""\s+""")

private fun duplicateKey(text: String): String = text.trim().replace(WHITESPACE_RUN, " ").lowercase()

/** AI 문장 하나에 문구 규칙을 적용한다 (Issue #87) */
private fun plain(text: String): String = PlainTextRules.clean(text)

/** 배열 필드의 항목. Jackson 3의 JsonNode.map은 컬렉션 map이 아니므로 명시적으로 꺼낸다. */
private fun JsonNode.items(field: String): List<JsonNode> = get(field).let { array -> (0 until array.size()).map { array.get(it) } }
