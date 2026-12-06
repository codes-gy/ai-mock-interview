package com.mockinterview.jobposting.domain

import java.net.URI
import java.net.URISyntaxException
import java.net.URL

/**
 * 공고 주소 입력 규칙 (REQ-JD-01, ADR-017). 공고는 주소로 등록하고, 서버가 그 페이지를 읽어 본문을 얻는다.
 * http, https만 받고 계정 정보(user:pass@)가 든 주소는 받지 않는다. 내부망 주소 차단은 페이지를 읽는 쪽(infra)이 한다.
 */
object PostingUrlPolicy {
    const val MAX_LENGTH = 2_048

    const val REQUIRED_MESSAGE = "공고 주소를 입력해 주세요"
    const val LENGTH_MESSAGE = "공고 주소는 ${MAX_LENGTH}자 이하여야 합니다"
    const val SCHEME_MESSAGE = "http:// 또는 https://로 시작하는 공고 주소를 입력해 주세요"
    const val FORMAT_MESSAGE = "공고 주소 형식이 올바르지 않습니다"
    const val USER_INFO_MESSAGE = "계정 정보가 들어간 주소는 쓸 수 없습니다"

    private val SCHEMES = setOf("http", "https")

    /** 저장하는 주소: 앞뒤 공백을 뺀 값 */
    fun normalize(url: String): String = url.trim()

    /** 규칙을 어기면 사용자에게 보여 줄 이유, 지키면 null */
    fun violation(url: String?): String? {
        val normalized = url?.let(::normalize).orEmpty()
        if (normalized.isEmpty()) return REQUIRED_MESSAGE
        if (normalized.length > MAX_LENGTH) return LENGTH_MESSAGE
        val uri = toUriOrNull(normalized) ?: return FORMAT_MESSAGE
        return when {
            uri.scheme?.lowercase() !in SCHEMES -> SCHEME_MESSAGE
            uri.host.isNullOrBlank() -> FORMAT_MESSAGE
            uri.rawUserInfo != null -> USER_INFO_MESSAGE
            else -> null
        }
    }

    /** 규칙을 지킨 주소를 [URI]로 바꾼다. 한글처럼 인코딩하지 않은 글자가 있으면 인코딩한다 */
    fun toUri(url: String): URI = requireNotNull(toUriOrNull(normalize(url))) { FORMAT_MESSAGE }

    private fun toUriOrNull(url: String): URI? =
        try {
            URI(url)
        } catch (_: URISyntaxException) {
            encoded(url)
        }

    @Suppress("DEPRECATION") // URL(String)은 주소를 나누는 데만 쓰고, 인코딩은 다중 인자 URI 생성자가 한다
    private fun encoded(url: String): URI? =
        try {
            val parsed = URL(url)
            URI(parsed.protocol, parsed.userInfo, parsed.host, parsed.port, parsed.path, parsed.query, parsed.ref)
        } catch (_: Exception) {
            null
        }
}
