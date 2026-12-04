package com.mockinterview.analysis.domain

import java.math.BigDecimal
import java.math.RoundingMode

/** 길이 판정 (REQ-ANA-01): 권장 범위보다 짧음, 범위 안, 김 */
enum class LengthStatus { SHORT, OK, LONG }

/** STAR 요소 (REQ-ANA-03). [guide]는 그 요소가 빠졌을 때 보여 줄 안내 */
enum class StarElement(val label: String, val guide: String) {
    SITUATION("상황", "상황: 언제, 어디서, 어떤 배경이었는지 먼저 말해 보세요."),
    TASK("과제", "과제: 그때 맡은 역할이나 풀어야 했던 목표를 말해 보세요."),
    ACTION("행동", "행동: 본인이 직접 한 일을 구체적으로 말해 보세요."),
    RESULT("결과", "결과: 행동으로 무엇이 달라졌는지 수치나 변화로 말해 보세요."),
}

data class StarResult(val present: List<StarElement>, val missing: List<StarElement>)

/** 답변 하나의 지표 */
data class AnswerMetrics(
    /** 공백을 뺀 글자 수 (보조 평면 문자도 한 글자) */
    val charCount: Int,
    val sentenceCount: Int,
    /** 문장당 평균 글자 수, 소수 첫째 자리 (HALF_UP) */
    val averageSentenceLength: BigDecimal,
    val lengthStatus: LengthStatus,
    /** 습관어별 등장 횟수 (등장한 것만, 목록 순서) */
    val fillerCounts: Map<String, Int>,
    val star: StarResult,
    /** 수치와 단위를 함께 쓴 횟수 */
    val quantitativeCount: Int,
) {
    val fillerTotal: Int get() = fillerCounts.values.sum()
}

/**
 * 답변 분석 지표 (기획서 6.10절 REQ-ANA-01~05). LLM을 쓰지 않는 순수 함수이고 변이 테스트 대상이다.
 * 같은 입력에는 항상 같은 결과를 낸다(무작위 값, 시각, 외부 상태를 쓰지 않음).
 *
 * - 길이: 공백을 뺀 글자 수. 문장은 `.`, `!`, `?`, `…`, 줄바꿈으로 나누고 연속된 부호는 한 번만 나눈다
 * - 습관어: 공백과 문장 부호로 나눈 어절이 습관어와 같거나 습관어 뒤에 "은", "는", "요"만 붙은 경우만 센다.
 *   그래서 "사실상", "음식", "어떻게"는 세지 않는다
 * - STAR: 요소별 신호 키워드가 하나라도 있으면 그 요소가 있다고 본다
 * - 정량 근거: 숫자(1,200이나 0.5 형태 포함) 바로 뒤나 한 칸 띄고 단위가 오는 경우
 */
object AnswerAnalyzer {
    /** 권장 길이 (기획서 6.10절 REQ-ANA-01) */
    const val MIN_RECOMMENDED_LENGTH = 300
    const val MAX_RECOMMENDED_LENGTH = 1_200

    /** 습관어 목록 (REQ-ANA-02) */
    val FILLERS = listOf("음", "어", "그러니까", "약간", "뭔가", "사실")

    /** 습관어 뒤에 붙어도 습관어로 보는 말 ("사실은", "그러니까요") */
    private val FILLER_SUFFIXES = listOf("", "은", "는", "요")

    /** STAR 요소별 신호 키워드 (REQ-ANA-03) */
    val STAR_SIGNALS: Map<StarElement, List<String>> = mapOf(
        StarElement.SITUATION to listOf("당시", "상황", "배경", "프로젝트", "환경", "근무", "재직"),
        StarElement.TASK to listOf("목표", "과제", "역할", "맡", "문제", "해야 했", "요구"),
        StarElement.ACTION to listOf("도입", "구현", "설계", "분석", "적용", "제안", "개선", "해결", "작성", "진행했"),
        StarElement.RESULT to listOf("결과", "줄였", "줄었", "늘렸", "늘었", "향상", "달성", "성과", "감소", "증가", "개선되", "절감"),
    )

    /** 정량 근거 단위 (REQ-ANA-04). 긴 것부터 맞춘다 */
    val UNITS = listOf(
        "퍼센트", "만원", "개월", "시간", "%", "명", "배", "ms", "초", "분", "일", "주", "년", "건", "개", "원", "억", "회", "번", "점",
        "KB", "MB", "GB", "TB", "rps", "tps", "qps",
    ).sortedByDescending { it.length }

    private val SENTENCE_END = Regex("""[.!?…。\n]+""")
    private val TOKEN_SPLIT = Regex("""[\s.,!?…~'"()\[\]{}:;/\-]+""")
    private val QUANTITY = Regex(
        """(?<![\d.,])(?:\d{1,3}(?:,\d{3})+|\d+)(?:\.\d+)? ?(?:${UNITS.joinToString("|") { Regex.escape(it) }})""",
    )

    fun analyze(text: String): AnswerMetrics {
        val charCount = text.codePoints().filter { !Character.isWhitespace(it) }.count().toInt()
        val sentenceCount = text.split(SENTENCE_END).count { it.isNotBlank() }
        val average = if (sentenceCount == 0) BigDecimal.ZERO.setScale(1)
        else BigDecimal(charCount).divide(BigDecimal(sentenceCount), 1, RoundingMode.HALF_UP)

        return AnswerMetrics(
            charCount = charCount,
            sentenceCount = sentenceCount,
            averageSentenceLength = average,
            lengthStatus = lengthStatus(charCount),
            fillerCounts = fillerCounts(text),
            star = star(text),
            quantitativeCount = QUANTITY.findAll(text).count(),
        )
    }

    fun lengthStatus(charCount: Int): LengthStatus = when {
        charCount < MIN_RECOMMENDED_LENGTH -> LengthStatus.SHORT
        charCount > MAX_RECOMMENDED_LENGTH -> LengthStatus.LONG
        else -> LengthStatus.OK
    }

    private fun fillerCounts(text: String): Map<String, Int> {
        val tokens = text.split(TOKEN_SPLIT).filter { it.isNotEmpty() }
        return FILLERS.associateWith { filler -> tokens.count { token -> FILLER_SUFFIXES.any { token == filler + it } } }
            .filterValues { it > 0 }
    }

    private fun star(text: String): StarResult {
        val present = StarElement.entries.filter { element -> STAR_SIGNALS.getValue(element).any { text.contains(it) } }
        return StarResult(present, StarElement.entries - present.toSet())
    }
}

/** 여러 답변의 지표 요약 (리포트 상단) */
data class MetricsSummary(
    val answerCount: Int,
    /** 답변당 평균 글자 수 (공백 제외), 소수 첫째 자리 */
    val averageCharCount: BigDecimal,
    val shortCount: Int,
    val longCount: Int,
    /** 습관어별 합계 (등장한 것만, 습관어 목록 순서) */
    val fillerCounts: Map<String, Int>,
    val quantitativeCount: Int,
    /** STAR 요소별로 그 요소가 빠진 답변 수 */
    val starMissingCounts: Map<StarElement, Int>,
) {
    val fillerTotal: Int get() = fillerCounts.values.sum()

    companion object {
        fun of(metrics: List<AnswerMetrics>): MetricsSummary {
            val average = if (metrics.isEmpty()) BigDecimal.ZERO.setScale(1)
            else BigDecimal(metrics.sumOf { it.charCount }).divide(BigDecimal(metrics.size), 1, RoundingMode.HALF_UP)
            return MetricsSummary(
                answerCount = metrics.size,
                averageCharCount = average,
                shortCount = metrics.count { it.lengthStatus == LengthStatus.SHORT },
                longCount = metrics.count { it.lengthStatus == LengthStatus.LONG },
                fillerCounts = AnswerAnalyzer.FILLERS.associateWith { f -> metrics.sumOf { it.fillerCounts[f] ?: 0 } }.filterValues { it > 0 },
                quantitativeCount = metrics.sumOf { it.quantitativeCount },
                starMissingCounts = StarElement.entries.associateWith { e -> metrics.count { e in it.star.missing } },
            )
        }
    }
}
