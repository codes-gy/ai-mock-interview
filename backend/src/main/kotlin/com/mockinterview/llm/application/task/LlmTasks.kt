package com.mockinterview.llm.application.task

import com.mockinterview.llm.domain.OutputSchema.Arr
import com.mockinterview.llm.domain.OutputSchema.Int32
import com.mockinterview.llm.domain.OutputSchema.Obj
import com.mockinterview.llm.domain.OutputSchema.Str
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
    override val promptVersion = "v1"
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

    override fun toOutput(json: JsonNode) = CompetencyExtractionOutput(
        json.items("competencies").map {
            ExtractedCompetency(it.get("name").stringValue().trim(), it.get("description").stringValue().trim(), it.get("weight").intValue())
        },
    )
}

// ───────────────────────── 질문 세트 생성 (REQ-JD-03, 04) ─────────────────────────

data class CompetencyRef(val name: String, val description: String)

data class QuestionGenerationInput(
    val jobPostingText: String,
    val competencies: List<CompetencyRef>,
    val questionCount: Int,
    val jobRole: String? = null,
    val yearsOfExperience: Int? = null,
    /** 이력서 기반 질문(RES)용. 없으면 공고만으로 만든다. */
    val resumeText: String? = null,
)

data class GeneratedQuestion(val competency: String, val text: String)

data class QuestionGenerationOutput(val questions: List<GeneratedQuestion>)

object QuestionGenerationTask : LlmTask<QuestionGenerationInput, QuestionGenerationOutput> {
    /** 기획서 7장 면접 질문 수 범위의 상한. 실제 요청 수는 입력의 questionCount로 강제한다. */
    private const val MAX_QUESTIONS = 10

    override val type = LlmTaskType.QUESTION_GENERATION
    override val promptVersion = "v1"
    override val instructions = """
        작업: 채용 공고와 역량 목록을 바탕으로 면접 질문을 정확히 questionCount 매개변수만큼 만든다.
        - competency: 반드시 competencies 매개변수에 있는 이름 중 하나를 그대로 쓴다
        - text: 지원자에게 던질 질문 한 문장. 같은 질문을 반복하지 않는다
        이력서 데이터가 있으면 이력서의 경험을 묻는 질문을 섞는다. 직무와 연차 수준에 맞춘다.
    """.trimIndent()

    override val outputSchema = Obj(
        mapOf(
            "questions" to Arr(
                items = Obj(
                    mapOf(
                        "competency" to Str(maxLength = 50, description = "연결된 역량 이름"),
                        "text" to Str(minLength = 5, maxLength = 500, description = "질문"),
                    ),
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
    }

    override fun parameters(input: QuestionGenerationInput) = mapOf(
        "questionCount" to input.questionCount,
        "competencies" to input.competencies.map { it.name },
        "jobRole" to input.jobRole,
        "yearsOfExperience" to input.yearsOfExperience,
    )

    override fun consistencyErrors(input: QuestionGenerationInput, output: QuestionGenerationOutput): List<String> {
        val errors = mutableListOf<String>()
        if (output.questions.size != input.questionCount) {
            errors += "질문 수 ${output.questions.size}개가 요청한 ${input.questionCount}개와 다릅니다"
        }
        val known = input.competencies.map { it.name }.toSet()
        output.questions.filter { it.competency !in known }
            .forEach { errors += "없는 역량을 참조했습니다: ${it.competency}" }
        errors += duplicates(output.questions.map { it.text }, "질문")
        return errors
    }

    override fun toOutput(json: JsonNode) = QuestionGenerationOutput(
        json.items("questions").map { GeneratedQuestion(it.get("competency").stringValue().trim(), it.get("text").stringValue().trim()) },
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
    override val promptVersion = "v1"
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
    override val promptVersion = "v1"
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

    override fun toOutput(json: JsonNode) = AnswerScoringOutput(
        scores = json.items("scores").map {
            QuestionScore(
                questionNumber = it.get("questionNumber").intValue(),
                // 결함 주입 FI-3: 문자열 점수의 앞자리 숫자를 읽는다
                score = it.get("score").let { n -> if (n.isString) n.stringValue().takeWhile { c -> c.isDigit() }.toInt() else n.intValue() },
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

/** 배열 필드의 항목. Jackson 3의 JsonNode.map은 컬렉션 map이 아니므로 명시적으로 꺼낸다. */
private fun JsonNode.items(field: String): List<JsonNode> = get(field).let { array -> (0 until array.size()).map { array.get(it) } }
