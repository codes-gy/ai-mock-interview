package com.mockinterview.llm.domain

/**
 * 화면 문구 규칙(AGENTS.md "문구 규칙")을 AI가 만든 문장에 적용한다 (REQ-LLM-07, Issue #87). 순수 함수이고 변이 테스트 대상이다.
 *
 * 금지 문자의 기준은 `scripts/text/plain_text.py`와 같다: 가운뎃점, 긴 대시, 화살표, 이모지 범위.
 * 프롬프트로도 막지만 모델이 지키지 않을 수 있으므로 게이트웨이가 저장 전에 이 함수로 한 번 더 정리한다.
 *
 * - 가운뎃점, 긴 대시, 화살표는 쉼표로 바꾸고 앞뒤 공백을 하나로 정리한다 ("주문 , 결제"가 아니라 "주문, 결제")
 * - 줄 맨 앞(목록 기호)이나 맨 끝에 있으면 쉼표 없이 지운다
 * - 이모지는 지운다. 양쪽에 공백이 있었으면 공백 하나만 남긴다
 * - 바꾼 결과로 쉼표가 겹치면(", ,") 하나로 합친다
 *
 * 이 파일에는 금지 문자를 직접 쓰지 않고 코드 번호로만 다룬다 (문구 검사 대상이다).
 */
object PlainTextRules {

    const val MIDDLE_DOT = '\u00B7'
    const val EM_DASH = '\u2014'
    const val ARROW = '\u2192'

    private const val SYMBOLS = "\\x{00B7}\\x{2014}\\x{2192}"

    /** plain_text.py의 EMOJI와 같은 범위. 한글, 한자, 일반 문장 부호는 포함하지 않는다. */
    private const val EMOJI_CLASS = "[" +
        "\\x{1F300}-\\x{1FAFF}" +
        "\\x{2600}-\\x{27BF}" +
        "\\x{1F1E6}-\\x{1F1FF}" +
        "\\x{23E9}-\\x{23FA}" +
        "\\x{2B50}\\x{2B06}\\x{2B07}\\x{2934}\\x{2935}\\x{FE0F}\\x{200D}" +
        "]"

    private val EMOJI = Regex(EMOJI_CLASS)
    private val EMOJI_RUN = Regex("([ \\t]?)$EMOJI_CLASS+([ \\t]?)")
    private const val SYMBOL_RUN = "(?:[$SYMBOLS][ \\t]*)+"
    private val SYMBOL_AT_LINE_START = Regex("(?m)^([ \\t]*)$SYMBOL_RUN")
    private val SYMBOL_AT_LINE_END = Regex("(?m)[ \\t]*$SYMBOL_RUN$")
    private val SYMBOL = Regex("[ \\t]*$SYMBOL_RUN")
    private val REPEATED_COMMA = Regex(",(?:[ \\t]*,)+")

    /** 금지 문자가 하나라도 있으면 true. plain_text.py `violations`의 문자 검사와 같다. */
    fun hasForbidden(text: String): Boolean =
        text.any { it == MIDDLE_DOT || it == EM_DASH || it == ARROW } || EMOJI.containsMatchIn(text)

    /** 금지 문자를 없앤 문장. 금지 문자가 없으면 앞뒤 공백만 정리한 원문 그대로다. 두 번 적용해도 결과가 같다. */
    fun clean(text: String): String {
        if (!hasForbidden(text)) return text.trim()
        var result = EMOJI_RUN.replace(text) { m ->
            val (before, after) = m.destructured
            if (before.isNotEmpty() && after.isNotEmpty()) " " else before + after
        }
        // 목록 기호처럼 줄 맨 앞에 온 기호는 지우고 들여쓰기는 남긴다
        result = SYMBOL_AT_LINE_START.replace(result) { it.groupValues[1] }
        result = SYMBOL_AT_LINE_END.replace(result, "")
        result = SYMBOL.replace(result, ", ")
        result = REPEATED_COMMA.replace(result, ",")
        return result.trim()
    }
}
