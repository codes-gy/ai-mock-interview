package com.mockinterview.auth.domain

/** 비밀번호 규칙 (기획서 REQ-AUTH-01: 8–72자). */
object PasswordPolicy {
    const val MIN_LENGTH = 8
    const val MAX_LENGTH = 72

    /** BCrypt는 72바이트까지만 사용한다. 그보다 긴 비밀번호는 뒷부분이 무시되므로 받지 않는다. */
    const val MAX_BYTES = 72

    const val LENGTH_MESSAGE = "비밀번호는 ${MIN_LENGTH}자 이상 ${MAX_LENGTH}자 이하여야 합니다"
    const val BYTES_MESSAGE = "비밀번호가 너무 깁니다 (한글 등은 한 글자가 여러 바이트로 계산됩니다)"

    fun exceedsBytes(password: String): Boolean = password.toByteArray(Charsets.UTF_8).size > MAX_BYTES

    /** 규칙을 어기면 사용자에게 보여 줄 이유를, 지키면 null을 돌려준다. */
    fun violation(password: String): String? = when {
        password.length !in MIN_LENGTH..MAX_LENGTH -> LENGTH_MESSAGE
        exceedsBytes(password) -> BYTES_MESSAGE
        else -> null
    }
}

/** 이메일 규칙. 프론트(사용자 경험용)와 같은 형식을 쓴다. */
object EmailPolicy {
    const val MAX_LENGTH = 254

    /** 로컬부@도메인.최상위 — 공백과 @ 중복은 허용하지 않는다. */
    const val PATTERN = "^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$"
    const val MESSAGE = "올바른 이메일 형식이 아닙니다"

    private val regex = Regex(PATTERN)

    fun isValid(email: String): Boolean = email.length <= MAX_LENGTH && regex.matches(email)

    fun normalize(email: String): String = email.trim().lowercase()
}
