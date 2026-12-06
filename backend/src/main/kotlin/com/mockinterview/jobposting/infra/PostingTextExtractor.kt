package com.mockinterview.jobposting.infra

import com.mockinterview.jobposting.domain.JobPostingPolicy
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.io.ByteArrayInputStream
import java.net.URI
import java.nio.charset.Charset

/**
 * 공고 페이지 HTML에서 공고 본문을 뽑는다 (REQ-JD-01, ADR-017).
 * 1. 채용 사이트가 검색 엔진용으로 넣는 구조화된 공고 정보(JSON-LD `JobPosting`)가 있으면 제목, 회사, 설명을 쓴다.
 * 2. 없으면 스크립트, 스타일, 메뉴, 머리말, 바닥글 같은 요소를 뺀 화면 글자를 줄 단위로 읽는다.
 * 본문은 최대 길이([JobPostingPolicy.MAX_TEXT_LENGTH])까지만 담는다. 본문 글자가 없으면 null.
 */
class PostingTextExtractor(private val json: ObjectMapper) {

    fun extract(body: ByteArray, contentType: String?, url: URI): String? {
        val document = Jsoup.parse(ByteArrayInputStream(body), charsetOf(contentType), url.toString())
        val text = fromStructuredData(document) ?: fromPage(document) ?: return null
        return truncate(text)
    }

    private fun fromStructuredData(document: org.jsoup.nodes.Document): String? {
        val posting = document.select("script[type=application/ld+json]").asSequence()
            .mapNotNull { runCatching { json.readTree(it.data()) }.getOrNull() }
            .mapNotNull(::findJobPosting)
            .firstOrNull() ?: return null
        val description = posting.path("description").asString("").let(::htmlToText)
        if (description.isBlank()) return null
        val title = posting.path("title").asString("").trim()
        val company = posting.path("hiringOrganization").path("name").asString("").trim()
        return listOf(title, company, description).filter { it.isNotBlank() }.joinToString("\n")
    }

    /** `@graph` 배열이나 여러 객체를 담은 배열 안에서도 `@type`이 JobPosting인 객체를 찾는다 */
    private fun findJobPosting(node: JsonNode): JsonNode? {
        if (node.isArray) return node.firstNotNullOfOrNull(::findJobPosting)
        if (!node.isObject) return null
        val type = node.path("@type")
        val isPosting = if (type.isArray) type.any { it.asString("") == "JobPosting" } else type.asString("") == "JobPosting"
        if (isPosting) return node
        return node.path("@graph").takeIf { it.isArray }?.let(::findJobPosting)
    }

    private fun fromPage(document: org.jsoup.nodes.Document): String? {
        val body = document.body() ?: return null
        body.select(NOISE).remove()
        val text = blockText(body)
        if (text.isBlank()) return null
        val title = document.title().trim()
        return if (title.isEmpty() || text.startsWith(title)) text else "$title\n$text"
    }

    /** 설명 안의 HTML을 글로 바꾼다. 한 번 더 이스케이프된(&lt;p&gt;) 설명도 처리한다 */
    private fun htmlToText(html: String): String {
        var text = blockText(Jsoup.parseBodyFragment(html).body())
        if (Regex("</?[a-zA-Z][^>]*>").containsMatchIn(text)) text = blockText(Jsoup.parseBodyFragment(text).body())
        return text
    }

    /** 블록 요소(문단, 목록 항목, 제목, 줄바꿈)마다 줄을 나누고, 줄 안의 공백은 하나로 줄인다 */
    private fun blockText(root: Element): String {
        val out = StringBuilder()
        root.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                when {
                    node is TextNode -> out.append(node.text())
                    node is Element && (node.isBlock || node.normalName() == "br") -> out.append('\n')
                }
            }

            override fun tail(node: Node, depth: Int) {
                if (node is Element && node.isBlock) out.append('\n')
            }
        })
        return out.lines()
            .map { it.replace(WHITESPACE, " ").trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
    }

    private fun truncate(text: String): String {
        val max = JobPostingPolicy.MAX_TEXT_LENGTH
        if (text.codePointCount(0, text.length) <= max) return text
        return text.substring(0, text.offsetByCodePoints(0, max)).trimEnd()
    }

    /** Content-Type에 문자 집합이 있으면 그것을, 없으면 null(페이지의 meta charset을 보고, 없으면 UTF-8) */
    private fun charsetOf(contentType: String?): String? =
        contentType?.split(';')
            ?.map { it.trim() }
            ?.firstOrNull { it.startsWith("charset=", ignoreCase = true) }
            ?.substringAfter('=')
            ?.trim('"', '\'', ' ')
            ?.takeIf { runCatching { Charset.isSupported(it) }.getOrDefault(false) }

    private companion object {
        const val NOISE = "script, style, noscript, template, svg, iframe, nav, header, footer, aside, form, button, dialog"
        val WHITESPACE = Regex("[\\s\\u00a0]+")
    }
}
