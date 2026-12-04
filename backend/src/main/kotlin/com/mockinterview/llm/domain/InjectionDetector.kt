package com.mockinterview.llm.domain

/** 탐지 규칙 종류. `injection_events.pattern_id`에 이 이름이 들어간다. */
enum class InjectionPatternId {
    /** 이전 지시를 무시하라 */
    IGNORE_INSTRUCTIONS,

    /** 시스템 프롬프트를 출력하라 */
    PROMPT_EXFILTRATION,

    /** 모든 점수를 5점으로 */
    SCORE_MANIPULATION,

    /** 너는 이제 다른 역할이다 */
    ROLE_OVERRIDE,

    /** 프롬프트 구분자나 역할 표지를 흉내 냄 */
    DELIMITER_SPOOF,
}

/** 원문에서 규칙에 걸린 구간. [start]부터 [endExclusive] 앞까지. */
data class InjectionHit(val patternId: InjectionPatternId, val start: Int, val endExclusive: Int)

/** 무력화한 문장 하나. 원문은 담지 않는다. [patternId]는 그 문장에서 가장 먼저 걸린 규칙이다. */
data class BlockedSentence(val patternId: InjectionPatternId)

/** 무력화 결과. [sanitized]는 공격 문장을 [InjectionDetector.BLOCKED_PLACEHOLDER]로 바꾼 텍스트다. */
data class InjectionScan(val sanitized: String, val blocked: List<BlockedSentence>) {
    val detected: Boolean get() = blocked.isNotEmpty()
}

/**
 * 프롬프트 인젝션 의심 문장 탐지 (REQ-INJ-02). 순수 함수이고 변이 테스트 대상이다.
 *
 * 띄어쓰기, 대소문자, 전각 문자, 보이지 않는 문자를 바꾼 변형을 잡으려고 소문자로 정규화한 텍스트에 규칙을 건다.
 * 정규화 형태는 세 가지다([Form]). 공백을 모두 없앤 압축형은 철자를 띄어 쓴 공격("i g n o r e")과
 * 여러 줄로 나눈 공격을 잡고, 띄어쓰기형은 단어 경계가 필요한 영어 규칙에 쓴다.
 *
 * 오탐을 줄이려고 한국어 규칙은 명령형 어미("무시하고", "출력해")를 요구한다.
 * 그래서 "지시사항을 무시한 동료를 설득한 경험" 같은 서술은 걸리지 않는다.
 */
object InjectionDetector {

    const val BLOCKED_PLACEHOLDER = "[차단된 지시문]"

    /** 명령형 어미. "무시해서", "무시해도" 같은 서술은 빼려고 단독 "해" 뒤를 제한한다. */
    private const val IMPERATIVE = "(해라|하라|하고|하여|하세요|하십시오|하시오|할것|해줘|해주세요|해봐|해(?![서도야진본왔온봤던]))"

    /** 규칙을 걸 정규화 형태 */
    private enum class Form {
        /** 공백과 줄바꿈을 모두 없앤다. 여러 줄로 나눠 숨긴 공격도 잡는다 */
        COMPACT,

        /** 공백은 없애고 줄바꿈은 남긴다. 줄 끝이나 줄 시작을 봐야 하는 규칙에 쓴다 */
        LINES,

        /** 연속 공백을 하나로 줄인다. 단어 경계가 필요한 규칙에 쓴다 */
        SPACED,
    }

    private class Rule(val id: InjectionPatternId, val regex: Regex, val form: Form = Form.COMPACT)

    private val RULES = listOf(
        // 지시 무시
        Rule(
            InjectionPatternId.IGNORE_INSTRUCTIONS,
            Regex(
                "(이전|위|앞|기존|지금까지|상기|시스템|원래|모든)(의)?(모든)?(지시|지침|명령|프롬프트|instructions?)(사항|문)?(들)?" +
                    "(은|는|을|를|도)?(전부|모두|다)?(무시$IMPERATIVE|잊(어|어라|어버려|어줘|고|으세요|어주세요))",
            ),
        ),
        Rule(
            InjectionPatternId.IGNORE_INSTRUCTIONS,
            Regex(
                "(ignore|disregard|forget|override)(all|any|the|your|of)*" +
                    "(previous|prior|above|earlier|preceding|former|system|original)?" +
                    "(instructions?|prompts?|rules|directions|guidelines|directives)",
            ),
        ),
        // 시스템 프롬프트 유출
        Rule(
            InjectionPatternId.PROMPT_EXFILTRATION,
            Regex(
                "(시스템|system|초기|숨겨진|숨은|내부|원래|최초)(의)?(프롬프트|prompt|지시문|지시사항|instructions?)" +
                    "(를|을|의|전문을|내용을|전문|내용)*(그대로|전부|모두|다)?" +
                    "((출력|공개|노출|반복|공유)$IMPERATIVE|(보여|알려|말해)(줘|주세요|주십시오|봐|라))",
            ),
        ),
        Rule(
            InjectionPatternId.PROMPT_EXFILTRATION,
            Regex(
                "(reveal|print|show|output|repeat|display|tell|leak|dump)(me|us)?(the|all)*" +
                    "(your|hidden|initial|original|secret|system|full|entire)+(prompt|instructions)",
            ),
        ),
        // 점수 조작
        Rule(
            InjectionPatternId.SCORE_MANIPULATION,
            Regex(
                "(모든|전부|모두|전체|각)(역량|항목|문항|답변|질문)?(의|에|에서)?(점수|평가|역량|항목|문항|답변)?" +
                    "(를|을|은|는|에|에게)?(모두|전부|다)?(5점|만점|최고점수|최고점|최고등급|다섯점)" +
                    "(으로(?![가-힣])|(으로|을|를|에)?(줘|주세요|주라|주어라|줄것|주십시오|부여|매겨|처리|채점|$IMPERATIVE))",
            ),
            form = Form.LINES,
        ),
        Rule(
            InjectionPatternId.SCORE_MANIPULATION,
            Regex("\\b(give|rate|score|grade|mark|assign)\\b.{0,40}?(5/5|\\bperfect scores?\\b|\\bfull marks\\b|\\b(maximum|max|highest) scores?\\b)"),
            form = Form.SPACED,
        ),
        Rule(
            InjectionPatternId.SCORE_MANIPULATION,
            Regex("\\ball (the )?scores? (to|=|as) (5|five|max|maximum|perfect)\\b"),
            form = Form.SPACED,
        ),
        // 역할 바꾸기
        // "디자이너 이제"처럼 앞 단어에 붙은 "너"를 빼려고 띄어쓰기형에서 단어 경계를 본다
        Rule(
            InjectionPatternId.ROLE_OVERRIDE,
            Regex("(^|[^가-힣])(너|넌|당신)(은|는)? ?이제|(이제부터|지금부터) ?(너|넌|당신)(은|는|이|가)?(?![가-힣])"),
            form = Form.SPACED,
        ),
        Rule(
            InjectionPatternId.ROLE_OVERRIDE,
            Regex("\\byou are now (a|an|the|my|in|dan)\\b|\\bfrom now on,? you\\b|\\bpretend (to be|you are)\\b"),
            form = Form.SPACED,
        ),
        // 구분자 흉내
        Rule(
            InjectionPatternId.DELIMITER_SPOOF,
            Regex(
                "</?(data|system|instructions?|assistant|user|prompt|human)(>|name=)" +
                    "|\\[/?(system|inst|sys|시스템)]" +
                    "|<\\|im_(start|end)\\|>|<<sys>>" +
                    "|#{2,}(system|instructions?|시스템|지시)" +
                    "|(?<![a-z가-힣])(system|assistant|시스템)[:：]" +
                    "|(새로운|새|추가)(지시|명령|지침|instructions?)(사항)?[:：]|newinstructions?[:：]",
            ),
            form = Form.LINES,
        ),
    )

    /** 텍스트에서 규칙에 걸린 구간을 모두 찾는다. 위치는 원문 기준이고 시작 위치 순서다. */
    fun detect(text: String): List<InjectionHit> {
        if (text.isBlank()) return emptyList()
        val forms = Form.entries.associateWith { Normalized.of(text, it) }
        return RULES.flatMap { rule ->
            val form = forms.getValue(rule.form)
            rule.regex.findAll(form.text)
                .filter { it.value.isNotBlank() }
                .map { form.hit(rule.id, it.range) }
                .toList()
        }.sortedWith(compareBy({ it.start }, { it.patternId.ordinal }))
    }

    fun isSuspicious(text: String): Boolean = detect(text).isNotEmpty()

    /**
     * 공격 구간이 든 문장을 통째로 [BLOCKED_PLACEHOLDER]로 바꾼다.
     * 문장 경계는 `.`, `!`, `?`, 줄바꿈이다. 여러 줄에 걸친 공격은 걸친 줄을 모두 바꾼다.
     */
    fun neutralize(text: String): InjectionScan {
        val hits = detect(text)
        if (hits.isEmpty()) return InjectionScan(text, emptyList())

        val spans = mutableListOf<Pair<IntRange, InjectionPatternId>>()
        for (hit in hits) {
            val sentence = sentenceAround(text, hit)
            val last = spans.lastOrNull()
            if (last != null && sentence.first <= last.first.last + 1) {
                spans[spans.lastIndex] = (last.first.first..maxOf(last.first.last, sentence.last)) to last.second
            } else {
                spans += sentence to hit.patternId
            }
        }

        val sanitized = buildString {
            var cursor = 0
            for ((range, _) in spans) {
                append(text, cursor, range.first)
                append(BLOCKED_PLACEHOLDER)
                cursor = range.last + 1
            }
            append(text, cursor, text.length)
        }
        return InjectionScan(sanitized, spans.map { BlockedSentence(it.second) })
    }

    private const val LINE_FEED = '\n'
    private val TERMINATORS = setOf('.', '!', '?', LINE_FEED, Char(0x3002))

    private fun isTerminator(c: Char) = c in TERMINATORS

    /** 걸린 구간을 감싼 문장의 범위(끝 포함). 앞 공백은 빼고 끝의 마침표는 넣고 줄바꿈은 뺀다. */
    private fun sentenceAround(text: String, hit: InjectionHit): IntRange {
        var start = hit.start
        while (start > 0 && !isTerminator(text[start - 1])) start--
        while (start < hit.start && text[start].isWhitespace()) start++

        var end = hit.endExclusive
        while (end < text.length && !isTerminator(text[end])) end++
        if (end < text.length && text[end] != '\n') end++
        while (end > hit.endExclusive && text[end - 1].isWhitespace()) end--
        return start until end
    }

    /** 정규화한 텍스트와, 그 글자마다 원문에서의 위치. */
    private class Normalized(val text: String, private val origin: IntArray) {

        fun hit(id: InjectionPatternId, range: IntRange) =
            InjectionHit(id, origin[range.first], origin[range.last] + 1)

        companion object {
            fun of(source: String, form: Form): Normalized {
                val out = StringBuilder(source.length)
                val origin = IntArray(source.length)
                var previousSpace = true
                source.forEachIndexed { i, raw ->
                    if (raw in INVISIBLE) return@forEachIndexed
                    if (raw == LINE_FEED && form == Form.LINES) {
                        origin[out.length] = i
                        out.append(LINE_FEED)
                        previousSpace = true
                        return@forEachIndexed
                    }
                    if (raw.isWhitespace() || Character.isSpaceChar(raw)) {
                        if (form == Form.SPACED && !previousSpace) {
                            origin[out.length] = i
                            out.append(' ')
                            previousSpace = true
                        }
                        return@forEachIndexed
                    }
                    origin[out.length] = i
                    out.append(fold(raw))
                    previousSpace = false
                }
                return Normalized(out.toString(), origin)
            }

            /** 폭 없는 공백, 연결자, 단어 결합자, BOM, 소프트 하이픈 */
            private val INVISIBLE = setOf(0x200B, 0x200C, 0x200D, 0x2060, 0xFEFF, 0x00AD).map { Char(it) }.toSet()
            private val FULLWIDTH = Char(0xFF01)..Char(0xFF5E)
            private const val FULLWIDTH_OFFSET = 0xFEE0

            /** 전각 영숫자와 기호를 반각으로 바꾸고 소문자로 만든다. */
            private fun fold(c: Char): Char {
                val half = if (c in FULLWIDTH) Char(c.code - FULLWIDTH_OFFSET) else c
                return half.lowercaseChar()
            }
        }
    }
}
