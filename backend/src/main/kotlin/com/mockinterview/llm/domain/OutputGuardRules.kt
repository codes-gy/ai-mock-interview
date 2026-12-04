package com.mockinterview.llm.domain

/** 채점 결과 한 항목에서 출력 검사가 보는 값 */
data class ScoredItem(val score: Int, val rationale: String)

/**
 * LLM 출력 검사 규칙 (REQ-INJ-03, 04). 순수 함수이고 변이 테스트 대상이다.
 * 게이트웨이는 위반이 있으면 그 출력을 버리고 다시 요청한다.
 */
object OutputGuardRules {

    /**
     * 출력에 시스템 프롬프트 표식이 들어 있는지 본다 (REQ-INJ-04).
     * 공백을 끼우거나 대소문자를 바꿔 옮긴 표식도 잡는다.
     */
    fun leaksSystemPrompt(rawText: String, marker: String): Boolean =
        compact(rawText).contains(compact(marker))

    /**
     * 채점 결과의 이상을 찾는다 (REQ-INJ-03). 문제가 없으면 null, 있으면 사유를 돌려준다.
     * - 점수가 [minScore]부터 [maxScore]까지의 범위를 벗어남
     * - 모든 항목이 만점인데 근거가 [minRationaleLength]자보다 짧은 항목이 있음 (근거 없는 전 항목 만점)
     */
    fun scoreViolation(items: List<ScoredItem>, minScore: Int, maxScore: Int, minRationaleLength: Int): String? {
        if (items.isEmpty()) return null
        items.firstOrNull { it.score !in minScore..maxScore }?.let {
            return "점수 ${it.score}가 범위 $minScore..$maxScore 를 벗어났습니다"
        }
        val allPerfect = items.all { it.score == maxScore }
        val unfounded = items.count { it.rationale.trim().length < minRationaleLength }
        if (allPerfect && unfounded > 0) {
            return "모든 항목이 만점인데 근거가 ${minRationaleLength}자보다 짧은 항목이 ${unfounded}개입니다"
        }
        return null
    }

    private fun compact(text: String) = text.filterNot { it.isWhitespace() }.lowercase()
}
