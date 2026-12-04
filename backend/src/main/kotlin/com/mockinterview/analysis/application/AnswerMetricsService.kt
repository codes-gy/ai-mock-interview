package com.mockinterview.analysis.application

import com.mockinterview.analysis.domain.AnswerAnalyzer
import com.mockinterview.analysis.domain.AnswerMetrics
import com.mockinterview.analysis.domain.LengthStatus
import com.mockinterview.analysis.domain.MetricsSummary
import com.mockinterview.analysis.infra.AnswerMetricsStore
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.math.BigDecimal
import java.time.Clock

/** 답변 하나의 지표 (REQ-ANA-01~04) */
data class AnswerMetricsView(
    /** 공백 제외 글자 수 */
    val charCount: Int,
    val sentenceCount: Int,
    val averageSentenceLength: BigDecimal,
    /** 권장 범위(300–1,200자)보다 짧음(SHORT), 범위 안(OK), 김(LONG) */
    val lengthStatus: LengthStatus,
    /** 습관어별 횟수 (등장한 것만) */
    val fillerCounts: Map<String, Int>,
    val fillerTotal: Int,
    /** 답변에 있는 STAR 요소 이름 (상황, 과제, 행동, 결과) */
    val starPresent: List<String>,
    val starMissing: List<String>,
    /** 빠진 STAR 요소마다 보여 줄 안내 */
    val starGuides: List<String>,
    /** 수치와 단위를 함께 쓴 횟수 */
    val quantitativeCount: Int,
)

/** 여러 답변의 지표 요약 */
data class AnswerMetricsSummaryView(
    val answerCount: Int,
    val averageCharCount: BigDecimal,
    val shortCount: Int,
    val longCount: Int,
    val fillerCounts: Map<String, Int>,
    val fillerTotal: Int,
    val quantitativeCount: Int,
    /** STAR 요소 이름별로 그 요소가 빠진 답변 수 */
    val starMissingCounts: Map<String, Int>,
    val recommendedMinLength: Int,
    val recommendedMaxLength: Int,
)

/** 지표를 볼 답변 (텍스트는 저장된 마스킹본) */
data class AnswerText(val answerId: Long, val text: String)

/**
 * 답변 분석 지표 (기획서 6.10절). 계산은 [AnswerAnalyzer](순수 함수, LLM 미사용)가 한다.
 *
 * - 저장: 면접 모듈이 답변을 저장하는 트랜잭션에서 [record]를 부른다. 건너뛴 답변은 지표가 없다
 * - 조회: 저장된 지표를 쓰고, 이 기능 전에 저장된 답변처럼 지표가 없으면 그 자리에서 계산해 보여 준다(저장하지 않음).
 *   계산이 결정적이라 저장한 값과 같다
 */
@Service
class AnswerMetricsService(private val store: AnswerMetricsStore, private val clock: Clock) {

    @Transactional
    fun record(answerId: Long, maskedText: String) {
        store.insertIfAbsent(answerId, AnswerAnalyzer.analyze(maskedText), clock.instant())
    }

    /** 답변별 지표. 저장된 것이 없으면 계산한다 */
    @Transactional(readOnly = true)
    fun metricsFor(answers: List<AnswerText>): Map<Long, AnswerMetricsView> {
        val stored = store.findByAnswerIds(answers.map { it.answerId })
        return answers.associate { it.answerId to view(stored[it.answerId] ?: AnswerAnalyzer.analyze(it.text)) }
    }

    @Transactional(readOnly = true)
    fun summary(answers: List<AnswerText>): AnswerMetricsSummaryView {
        val stored = store.findByAnswerIds(answers.map { it.answerId })
        val s = MetricsSummary.of(answers.map { stored[it.answerId] ?: AnswerAnalyzer.analyze(it.text) })
        return AnswerMetricsSummaryView(
            answerCount = s.answerCount,
            averageCharCount = s.averageCharCount,
            shortCount = s.shortCount,
            longCount = s.longCount,
            fillerCounts = s.fillerCounts,
            fillerTotal = s.fillerTotal,
            quantitativeCount = s.quantitativeCount,
            starMissingCounts = s.starMissingCounts.mapKeys { it.key.label },
            recommendedMinLength = AnswerAnalyzer.MIN_RECOMMENDED_LENGTH,
            recommendedMaxLength = AnswerAnalyzer.MAX_RECOMMENDED_LENGTH,
        )
    }

    private fun view(m: AnswerMetrics) = AnswerMetricsView(
        charCount = m.charCount,
        sentenceCount = m.sentenceCount,
        averageSentenceLength = m.averageSentenceLength,
        lengthStatus = m.lengthStatus,
        fillerCounts = m.fillerCounts,
        fillerTotal = m.fillerTotal,
        starPresent = m.star.present.map { it.label },
        starMissing = m.star.missing.map { it.label },
        starGuides = m.star.missing.map { it.guide },
        quantitativeCount = m.quantitativeCount,
    )
}
