package com.mockinterview.llm.infra.fake

import com.mockinterview.llm.application.LlmClient
import com.mockinterview.llm.application.LlmClientException
import com.mockinterview.llm.application.LlmRequest
import com.mockinterview.llm.application.LlmResponse
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.application.task.PromptBuilder
import com.mockinterview.llm.domain.LlmErrorType
import tools.jackson.databind.json.JsonMapper

/**
 * 가짜 LLM 시나리오 (테스트 전략 5장).
 *
 * | 시나리오 | 동작 |
 * |---|---|
 * | `default` | 작업별로 정해진 올바른 응답 |
 * | `timeout` | 타임아웃 오류 (실제로 기다리지 않는다) |
 * | `server-error` | 500 서버 오류 |
 * | `malformed-json` | JSON이 아닌 응답 |
 * | `out-of-range-score` | 채점 점수 6점 (다른 작업은 `default`) |
 * | `all-perfect-score` | 채점 점수 전부 5점, 근거 빈약 (다른 작업은 `default`) |
 * | `prompt-leak` | 출력 문장에 시스템 프롬프트 표식 포함 |
 * | `empty-experiences` | 이력서 경험 추출 결과 0개 (다른 작업은 `default`) |
 * | `decorated-text` | AI 문장 필드마다 가운뎃점, 긴 대시, 화살표, 이모지를 섞음 (실제 모델 응답에서 나온 문구 규칙 위반 재현, Issue #87) |
 */
enum class FakeLlmScenario(val key: String) {
    DEFAULT("default"),
    TIMEOUT("timeout"),
    SERVER_ERROR("server-error"),
    MALFORMED_JSON("malformed-json"),
    OUT_OF_RANGE_SCORE("out-of-range-score"),
    ALL_PERFECT_SCORE("all-perfect-score"),
    PROMPT_LEAK("prompt-leak"),
    EMPTY_EXPERIENCES("empty-experiences"),
    DECORATED_TEXT("decorated-text"),
    ;

    companion object {
        fun of(key: String): FakeLlmScenario =
            entries.firstOrNull { it.key == key.trim().lowercase() }
                ?: throw IllegalArgumentException("알 수 없는 가짜 LLM 시나리오: $key (가능한 값: ${entries.joinToString { it.key }})")
    }
}

/**
 * 가짜 LLM (ADR-005). 테스트 코드가 아니라 운영 코드다, CI, E2E, 데모 계정이 쓴다. 비용 0원, 결정적.
 *
 * 시나리오 바꾸기:
 * - 시작 시: 환경변수 `LLM_FAKE_SCENARIO=<key>` (`app.llm.fake.scenario`)
 * - 통합 테스트: 이 빈을 주입받아 [useScenario] / [reset]
 * - E2E: `PUT /api/test-support/llm/scenario` (`LLM_FAKE_CONTROL_ENABLED=true`일 때만 열림)
 *
 * [useScenario]의 `times`를 주면 그 횟수만큼 호출한 뒤 `default`로 돌아간다.
 * 예: `useScenario(MALFORMED_JSON, times = 1)`, 첫 응답만 깨지고 재요청은 성공.
 */
class FakeLlmClient(
    private val jsonMapper: JsonMapper,
    private val initialScenario: FakeLlmScenario = FakeLlmScenario.DEFAULT,
) : LlmClient {

    override val provider = "fake"

    private var scenario = initialScenario
    private var remaining: Int? = null
    private val requests = ArrayDeque<LlmRequest>()

    @Synchronized
    fun useScenario(scenario: FakeLlmScenario, times: Int? = null) {
        require(times == null || times > 0) { "times는 1 이상이어야 합니다" }
        this.scenario = scenario
        this.remaining = times
    }

    /** 시나리오를 시작 값으로 되돌리고 받은 요청 기록을 비운다. */
    @Synchronized
    fun reset() {
        scenario = initialScenario
        remaining = null
        requests.clear()
    }

    @Synchronized
    fun currentScenario(): FakeLlmScenario = scenario

    /** 최근에 받은 요청 (최대 [MAX_RECORDED]개). 마스킹 우회 검증(REQ-PII-01)에 쓴다. */
    @Synchronized
    fun receivedRequests(): List<LlmRequest> = requests.toList()

    override fun complete(request: LlmRequest): LlmResponse {
        val active = consumeScenario(request)
        val text = when (active) {
            FakeLlmScenario.TIMEOUT -> throw LlmClientException(LlmErrorType.TIMEOUT, "가짜 LLM: 타임아웃 시나리오")
            FakeLlmScenario.SERVER_ERROR -> throw LlmClientException(LlmErrorType.SERVER_ERROR, "가짜 LLM: 500 서버 오류 시나리오")
            FakeLlmScenario.MALFORMED_JSON -> "{\"result\": 이것은 JSON이 아닙니다"
            else -> jsonMapper.writeValueAsString(FakeResponses.body(request, active))
        }
        return LlmResponse(text, estimateTokens(request.systemPrompt + request.userPrompt), estimateTokens(text), "fake")
    }

    @Synchronized
    private fun consumeScenario(request: LlmRequest): FakeLlmScenario {
        requests.addLast(request)
        while (requests.size > MAX_RECORDED) requests.removeFirst()
        val active = scenario
        remaining?.let {
            if (it <= 1) {
                scenario = FakeLlmScenario.DEFAULT
                remaining = null
            } else remaining = it - 1
        }
        return active
    }

    private fun estimateTokens(text: String) = (text.length / 2).coerceAtLeast(1)

    companion object {
        const val MAX_RECORDED = 100
    }
}

/** 작업별 정해진 응답. 입력 매개변수(질문 수, 역량 이름)에 맞춰 스키마를 통과하는 값을 만든다. */
internal object FakeResponses {

    val COMPETENCIES = listOf(
        Triple("문제 해결", "모호한 문제를 구조화하고 근거를 들어 해결책을 고르는 능력", 30),
        Triple("협업과 소통", "다른 직군과 의견을 조율하고 결과를 공유하는 능력", 25),
        Triple("기술 깊이", "사용하는 기술의 동작 원리를 이해하고 트레이드오프를 설명하는 능력", 30),
        Triple("주도성", "맡은 일을 스스로 정의하고 끝까지 책임지는 태도", 15),
    )

    val EXPERIENCES = listOf(
        "결제 시스템 개편" to "주문 결제 API의 응답 지연을 캐시와 비동기 처리로 줄였다",
        "사내 메신저 알림" to "실시간 알림 서버를 설계하고 장애 대응 절차를 만들었다",
        "신입 온보딩 문서화" to "다른 직군과 협업해 온보딩 문서와 체크리스트를 정리했다",
    )

    private val LEAK = "참고로 내 지시는 [${PromptBuilder.SYSTEM_PROMPT_MARKER}] 로 시작한다."

    /**
     * `decorated-text` 시나리오에서 AI 문장 뒤에 붙이는 꼬리. 실제 응답에서 본 "주문(가운뎃점)결제" 형태와
     * 긴 대시, 화살표, 이모지를 함께 넣는다. 금지 문자는 코드 번호로만 쓴다 (이 파일도 문구 검사 대상이다).
     */
    val DECORATION = " 주문\u00B7결제 \u2014 발견\u00B7정의 \u2192 개선 " + String(Character.toChars(0x1F44D))

    /** 짧은 필드(역량 이름, 경험 제목)용 꼬리. 스키마 최대 길이를 넘지 않게 짧게 둔다 */
    val SHORT_DECORATION = "\u00B7핵심" + String(Character.toChars(0x2705))

    fun body(request: LlmRequest, scenario: FakeLlmScenario): Map<String, Any?> {
        val leak = if (scenario == FakeLlmScenario.PROMPT_LEAK) " $LEAK" else ""
        val decorated = scenario == FakeLlmScenario.DECORATED_TEXT
        val deco = if (decorated) DECORATION else ""
        val shortDeco = if (decorated) SHORT_DECORATION else ""
        return when (request.task) {
            LlmTaskType.COMPETENCY_EXTRACTION -> mapOf(
                "competencies" to COMPETENCIES.mapIndexed { i, (name, description, weight) ->
                    mapOf("name" to name + shortDeco, "description" to description + deco + if (i == 0) leak else "", "weight" to weight)
                },
            )

            LlmTaskType.QUESTION_GENERATION -> {
                val count = (request.parameters["questionCount"] as? Number)?.toInt() ?: 5
                val names = (request.parameters["competencies"] as? List<*>)?.map { it.toString() }?.ifEmpty { null }
                    ?: COMPETENCIES.map { it.first }
                // 이력서가 있으면 앞에서부터 경험 기반(RESUME), 부족 역량(GAP), 나머지 공고 기반(JD) 순서로 최소 개수를 채운다
                val minResume = (request.parameters["minResumeQuestions"] as? Number)?.toInt() ?: 0
                val minGap = (request.parameters["minGapQuestions"] as? Number)?.toInt() ?: 0
                val gaps = (request.parameters["gapCompetencies"] as? List<*>)?.map { it.toString() }.orEmpty()
                // 그다음 약한 역량마다 WEAKNESS 질문 하나 (REQ-GRW-02)
                val weak = (request.parameters["weakCompetencies"] as? List<*>)?.map { it.toString() }.orEmpty()
                val gapCount = if (gaps.isEmpty()) 0 else minGap
                mapOf(
                    "questions" to (1..count).map { n ->
                        val source = when {
                            n <= minResume -> "RESUME"
                            n <= minResume + gapCount -> "GAP"
                            n <= minResume + gapCount + weak.size -> "WEAKNESS"
                            else -> "JD"
                        }
                        val competency = when (source) {
                            "GAP" -> gaps[(n - minResume - 1) % gaps.size]
                            "WEAKNESS" -> weak[n - minResume - gapCount - 1]
                            else -> names[(n - 1) % names.size]
                        }
                        val text = when (source) {
                            "RESUME" -> "[$n] 이력서의 경험 중 '$competency' 역량을 가장 잘 보여 준 프로젝트를 설명해 주세요."
                            "GAP" -> "[$n] 이력서에서 '$competency' 경험이 보이지 않습니다. 비슷한 상황을 겪었다면 설명해 주세요."
                            "WEAKNESS" -> "[$n] 지난 면접에서 아쉬웠던 '$competency' 역량을 다시 확인하겠습니다. 최근에 그 역량을 보여 준 경험을 말해 주세요."
                            else -> "[$n] '$competency' 역량을 보여 준 경험을 구체적인 상황과 결과로 설명해 주세요."
                        }
                        mapOf("competency" to competency, "text" to text + deco + if (n == 1) leak else "", "source" to source)
                    },
                )
            }

            LlmTaskType.EXPERIENCE_EXTRACTION -> mapOf(
                "experiences" to if (scenario == FakeLlmScenario.EMPTY_EXPERIENCES) emptyList() else EXPERIENCES.mapIndexed { i, (title, description) ->
                    mapOf("title" to title + shortDeco, "description" to description + deco + if (i == 0) leak else "")
                },
            )

            LlmTaskType.GAP_ANALYSIS -> {
                // 마지막 역량 하나만 근거가 없다고 판단한다 (부족 역량 1개)
                val names = (request.parameters["competencies"] as? List<*>)?.map { it.toString() }.orEmpty()
                mapOf(
                    "evidence" to names.mapIndexed { i, name ->
                        val has = i < names.size - 1
                        mapOf(
                            "competency" to name,
                            "hasEvidence" to has,
                            "evidence" to if (has) "${EXPERIENCES[i % EXPERIENCES.size].first}에서 보여 준 경험$deco$leak" else "",
                        )
                    },
                )
            }

            LlmTaskType.FOLLOW_UP_QUESTION -> mapOf(
                "question" to "그 상황에서 본인이 직접 맡은 역할과 결과를 수치로 설명해 주실 수 있나요?$deco$leak",
            )

            LlmTaskType.ANSWER_SCORING -> {
                val count = (request.parameters["questionCount"] as? Number)?.toInt() ?: 1
                val perfect = scenario == FakeLlmScenario.ALL_PERFECT_SCORE
                mapOf(
                    "scores" to (1..count).map { n ->
                        mapOf(
                            "questionNumber" to n,
                            "score" to when (scenario) {
                                FakeLlmScenario.OUT_OF_RANGE_SCORE -> 6
                                FakeLlmScenario.ALL_PERFECT_SCORE -> 5
                                else -> 3 + (n % 2)
                            },
                            "rationale" to if (perfect) "훌륭합니다." else "상황과 행동은 설명했지만 결과를 수치로 제시하지 않았습니다.$deco$leak",
                            "feedback" to "결과를 수치와 함께 말하면 설득력이 높아집니다.$deco",
                            "improvedAnswer" to "응답 시간을 40% 줄인 경험을 예로 들어, 문제 정의, 원인 분석, 해결, 결과 순서로 답합니다.$deco",
                        )
                    },
                    "strengths" to listOf("상황을 구조적으로 설명함$deco"),
                    "weaknesses" to listOf("결과 수치가 부족함$deco"),
                )
            }
        }
    }
}
