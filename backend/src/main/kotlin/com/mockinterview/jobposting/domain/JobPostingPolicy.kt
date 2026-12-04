package com.mockinterview.jobposting.domain

/**
 * 공고 입력 규칙 (기획서 REQ-JD-01, 04 / 7장 "공고 본문 길이 50–10,000자").
 * 프론트(`features/job-postings/validation.ts`)도 같은 값을 쓰지만 판단 기준은 여기다.
 */
object JobPostingPolicy {
    const val MIN_TEXT_LENGTH = 50
    const val MAX_TEXT_LENGTH = 10_000
    const val MAX_JOB_ROLE_LENGTH = 50
    const val MIN_YEARS = 0
    const val MAX_YEARS = 50

    const val BLANK_MESSAGE = "공고 본문을 입력해 주세요"
    const val LENGTH_MESSAGE = "공고 본문은 ${MIN_TEXT_LENGTH}자 이상 ${MAX_TEXT_LENGTH}자 이하여야 합니다"
    const val JOB_ROLE_MESSAGE = "직무는 ${MAX_JOB_ROLE_LENGTH}자 이하여야 합니다"
    const val YEARS_MESSAGE = "연차는 ${MIN_YEARS}–${MAX_YEARS}년 사이여야 합니다"

    /** 저장하는 본문: 앞뒤 공백을 뺀 값. 길이도 이 값으로 센다. */
    fun normalize(text: String): String = text.trim()

    /** 글자 수: 이모지 같은 보조 평면 문자도 한 글자 */
    fun length(text: String): Int = text.codePointCount(0, text.length)

    /** 규칙을 어기면 사용자에게 보여 줄 이유, 지키면 null */
    fun textViolation(text: String): String? {
        val normalized = normalize(text)
        return when {
            normalized.isEmpty() -> BLANK_MESSAGE
            length(normalized) !in MIN_TEXT_LENGTH..MAX_TEXT_LENGTH -> LENGTH_MESSAGE
            else -> null
        }
    }

    /** 직무는 선택 입력. 빈 문자열은 입력하지 않은 것으로 본다. */
    fun normalizeJobRole(jobRole: String?): String? = jobRole?.trim()?.ifEmpty { null }

    fun jobRoleViolation(jobRole: String?): String? {
        val normalized = normalizeJobRole(jobRole) ?: return null
        return if (length(normalized) > MAX_JOB_ROLE_LENGTH) JOB_ROLE_MESSAGE else null
    }

    fun yearsViolation(years: Int?): String? =
        if (years != null && years !in MIN_YEARS..MAX_YEARS) YEARS_MESSAGE else null
}

/** 질문 세트 규칙 (기획서 REQ-JD-03 / 7장 "면접 질문 수 기본 5, 범위 3–10"). */
object QuestionSetPolicy {
    const val MIN_COUNT = 3
    const val MAX_COUNT = 10
    const val DEFAULT_COUNT = 5

    const val COUNT_MESSAGE = "질문 수는 ${MIN_COUNT}–${MAX_COUNT}개여야 합니다"

    fun countViolation(count: Int): String? = if (count !in MIN_COUNT..MAX_COUNT) COUNT_MESSAGE else null

    /** 이력서가 있을 때 경험 기반 질문의 최소 비율 (기획서 REQ-RES-04: 40%, 올림) */
    const val RESUME_QUESTION_PERCENT = 40

    /** 이력서 경험 기반 질문의 최소 개수: 질문 수의 40%를 올림한다. 3개면 2개 (REQ-RES-04 경계) */
    fun minResumeQuestions(count: Int): Int = (count * RESUME_QUESTION_PERCENT + 99) / 100

    /** 부족 역량 질문의 최소 개수: 부족 역량이 있으면 1개, 없으면 0개 (REQ-RES-04) */
    fun minGapQuestions(gapCompetencies: List<String>): Int = if (gapCompetencies.isEmpty()) 0 else 1

    /**
     * 약한 역량 질문(REQ-GRW-02)에 줄 자리: 이력서 배분(경험 기반, 부족 역량 최소 개수)을 먼저 채운 나머지.
     * 이력서 규칙(REQ-RES-04)은 개수가 정해진 요구라서 약한 역량보다 먼저 지킨다
     */
    fun weaknessSlots(count: Int, minResume: Int, minGap: Int): Int = (count - minResume - minGap).coerceAtLeast(0)

    /**
     * 이번 질문 세트에 넣을 약한 역량. [weakest]는 약한 순서대로 온 역량 이름(다른 공고의 이름일 수 있다)이고,
     * 지금 공고에 있는 역량만 공고의 이름으로 바꿔 [slots]개까지 돌려준다. 이름은 공백, 대소문자 차이를 무시하고 맞춘다
     */
    fun pickWeakCompetencies(weakest: List<String>, postingCompetencies: List<String>, slots: Int): List<String> {
        val byKey = postingCompetencies.associateBy(::normalizeForComparison)
        return weakest.mapNotNull { byKey[normalizeForComparison(it)] }.distinct().take(slots.coerceAtLeast(0))
    }

    /** 비교용 키: 대소문자와 공백 차이를 무시한다 */
    fun normalizeForComparison(text: String): String = text.trim().lowercase().replace(Regex("\\s+"), " ")

    /** 같은 질문으로 보이는 것들의 비교 키 (중복이 없으면 빈 목록) */
    fun duplicates(texts: List<String>): List<String> =
        texts.groupBy(::normalizeForComparison).filterValues { it.size > 1 }.keys.toList()
}
