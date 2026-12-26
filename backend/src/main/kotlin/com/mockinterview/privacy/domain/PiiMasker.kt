package com.mockinterview.privacy.domain

/**
 * 텍스트에서 개인정보를 찾아 표기로 바꾸는 순수 함수 (기획서 6.6절, REQ-PII-02부터 06까지).
 *
 * | 대상 | 표기 | 규칙 |
 * |------|------|------|
 * | 이메일 | `[이메일]` | `로컬@도메인.최상위`, 로컬에 점, 플러스, 밑줄, 하이픈 허용 |
 * | 주민등록번호 | `[주민번호]` | `YYMMDD-GNNNNNN`, 하이픈은 없어도 된다. 월 01부터 12, 일 01부터 31, 성별 자리 G는 1부터 4. 규칙이 우연히 맞는 13자리 숫자도 가려질 수 있다(과잉 마스킹 허용) |
 * | 전화번호 | `[전화번호]` | 휴대폰(01x), 지역번호(02, 0[3-6][1-5]), 070. `+82` 국가번호 허용, 구분자는 하이픈, 공백, 점 또는 없음 |
 * | 주소 | `[주소]` | 시도 + 시군구(1개나 2개) + 읍면(선택) + 로, 길, 동, 가, 리 + 번지. 뒤의 동, 호, 층도 함께 |
 * | 이름 | `[이름]` | `이름:`, `성명:`, `Name:` 라벨 뒤의 값. 그 이름이 같은 텍스트에 다시 나오면 그곳도 |
 *
 * 한계: 라벨 없이 나오는 이름(이력서 속 제3자 포함)은 패턴으로 구별할 수 없어 가리지 않는다.
 * 2글자 이름은 다른 낱말 속에서도 가려질 수 있다(과잉 마스킹은 허용한다).
 *
 * 한 번 가린 결과에서 새로 드러나는 값까지 가리기 위해 결과가 더 바뀌지 않을 때까지 반복한다.
 * 그래서 `mask(mask(x)) == mask(x)`가 성립한다.
 */
object PiiMasker {

    const val PHONE = "[전화번호]"
    const val EMAIL = "[이메일]"
    const val RESIDENT_NUMBER = "[주민번호]"
    const val ADDRESS = "[주소]"
    const val NAME = "[이름]"

    private const val MAX_PASSES = 5

    private val EMAIL_PATTERN = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}""")

    private val RESIDENT_NUMBER_PATTERN =
        Regex("""(?<!\d)\d{2}(?:0[1-9]|1[0-2])(?:0[1-9]|[12]\d|3[01])-?[1-4]\d{6}(?!\d)""")

    private val PHONE_PATTERN =
        Regex("""(?:\+82[ -]?0?|(?<!\d)0)(?:1[016789]|2|[3-6][1-5]|70)[-. ]?\d{3,4}[-. ]?\d{4}(?!\d)""")

    private const val PROVINCE =
        "(?:서울|부산|대구|인천|광주|대전|울산|세종|경기|강원|충청북|충청남|충북|충남|전라북|전라남|전북|전남|경상북|경상남|경북|경남|제주)" +
            "(?:특별자치시|특별자치도|특별시|광역시|시|도)?"
    private val ADDRESS_PATTERN = Regex(
        "(?<![가-힣])$PROVINCE" +
            "(?:[ \\t]+[가-힣]+(?:시|군|구)){1,2}" + // 시군구
            "(?:[ \\t]+[가-힣]+(?:읍|면))?" + // 읍면
            "[ \\t]+[가-힣A-Za-z0-9]+(?:로|길|동|가|리)" + // 도로명이나 법정동
            "[ \\t]*\\d+(?:-\\d+)?(?:번지)?(?!\\d)" + // 번지
            "(?:[ \\t]*,?[ \\t]*\\d+동)?(?:[ \\t]*\\d+호)?(?:[ \\t]*\\d+층)?", // 상세 주소
    )

    private val NAME_LABEL_PATTERN = Regex(
        """(?<![가-힣A-Za-z])(?:이름|성명|(?i:name))[ \t]*[:：][ \t]*([가-힣]{2,4}(?![가-힣])|[A-Z][a-z]+(?: [A-Z][a-z]+){0,2}(?![A-Za-z]))""",
    )

    /** 텍스트 하나를 가린다. */
    fun mask(text: String): String = maskAll(listOf(text)).single()

    /**
     * 여러 텍스트를 함께 가린다. 어느 한 텍스트의 이름 항목에서 찾은 이름은 모든 텍스트에서 가린다.
     * 한 번의 LLM 요청에 들어가는 데이터 영역들처럼 같은 사람에 대한 텍스트를 묶어서 넘긴다.
     */
    fun maskAll(texts: List<String>): List<String> {
        var current = texts
        repeat(MAX_PASSES) {
            val next = maskOnce(current)
            if (next == current) return next
            current = next
        }
        return current
    }

    private fun maskOnce(texts: List<String>): List<String> {
        val patterned = texts.map { maskPatterns(it) }
        val names = patterned.flatMap { text -> NAME_LABEL_PATTERN.findAll(text).map { it.groupValues[1] } }.toSet()
        return patterned.map { text -> names.fold(text) { acc, name -> maskName(acc, name) } }
    }

    private fun maskPatterns(text: String): String = text
        .replace(EMAIL_PATTERN, EMAIL)
        .replace(RESIDENT_NUMBER_PATTERN, RESIDENT_NUMBER)
        .replace(PHONE_PATTERN, PHONE)
        .replace(ADDRESS_PATTERN, ADDRESS)

    /** 한글 이름은 앞에 한글이 붙지 않은 곳(뒤의 조사는 허용), 영문 이름은 단어 단위로 가린다. */
    private fun maskName(text: String, name: String): String {
        val escaped = Regex.escape(name)
        val pattern = if (name.first() in '가'..'힣') {
            Regex("(?<![가-힣])$escaped")
        } else {
            Regex("(?<![A-Za-z])$escaped(?![A-Za-z])", RegexOption.IGNORE_CASE)
        }
        return text.replace(pattern, NAME)
    }
}
