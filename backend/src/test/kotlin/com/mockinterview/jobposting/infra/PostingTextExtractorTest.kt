package com.mockinterview.jobposting.infra

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.net.URI

/** REQ-JD-01 공고 페이지에서 본문 뽑기. 회사와 공고는 모두 가상이다 */
class PostingTextExtractorTest {

    private val extractor = PostingTextExtractor(JsonMapper.builder().build())
    private val url = URI("https://jobs.example.com/1")

    private fun extract(html: String) = extractor.extract(html.toByteArray(), "text/html; charset=utf-8", url)

    @Test
    fun `REQ-JD-01 구조화된 공고 정보(JSON-LD JobPosting)가 있으면 제목과 설명을 본문으로 쓴다`() {
        val html = """
            <html><head><title>사이트 이름</title>
            <script type="application/ld+json">
              {"@context":"https://schema.org","@graph":[{"@type":"Organization","name":"가상 회사"},
               {"@type":"JobPosting","title":"백엔드 개발자","description":"<p>주문 결제 API를 설계합니다.</p><ul><li>Kotlin 경력 3년</li><li>쿼리 튜닝 경험</li></ul>"}]}
            </script></head>
            <body><nav>메뉴</nav><p>다른 공고 추천</p></body></html>
        """.trimIndent()

        val text = extract(html)!!

        text shouldContain "백엔드 개발자"
        text shouldContain "주문 결제 API를 설계합니다."
        text shouldContain "Kotlin 경력 3년\n"
        text shouldNotContain "<p>"
        text shouldNotContain "다른 공고 추천"
    }

    @Test
    fun `REQ-JD-01 구조화된 정보가 없으면 메뉴, 스크립트, 머리말과 바닥글을 빼고 본문 글자를 줄 단위로 읽는다`() {
        val html = """
            <html><head><title>백엔드 개발자 채용</title><style>p{color:red}</style></head>
            <body><header>로그인 회원가입</header><nav>채용 홈</nav>
            <main><h1>백엔드 개발자</h1><p>담당 업무</p><ul><li>주문 API 설계</li><li>성능 개선</li></ul><p>자격 요건: Kotlin과 Spring Boot 경력 3년 이상, 장애 대응 경험</p><script>track()</script></main>
            <footer>회사 소개 개인정보처리방침</footer></body></html>
        """.trimIndent()

        val text = extract(html)!!

        text shouldContain "백엔드 개발자 채용"
        text shouldContain "담당 업무\n"
        text shouldContain "주문 API 설계\n성능 개선"
        listOf("로그인", "채용 홈", "track()", "color:red", "개인정보처리방침").forEach { text shouldNotContain it }
    }

    @Test
    fun `REQ-JD-01 경계 메뉴와 머리말을 빼고 나니 본문이 50자보다 짧으면 머리말과 옆 칸까지 다시 읽는다`() {
        val html = """
            <html><body><header><h1>백엔드 개발자 채용</h1><p>주문과 결제 API를 설계하고 운영할 개발자를 찾습니다. Kotlin 경력 3년 이상.</p></header>
            <main><p>지원하기</p></main></body></html>
        """.trimIndent()

        extract(html)!! shouldContain "주문과 결제 API를 설계하고 운영할 개발자를 찾습니다."
    }

    @Test
    fun `REQ-JD-01 본문 전체가 form 안에 든 페이지(ASP NET 같은 옛 채용 사이트)도 본문을 읽는다`() {
        val html = """
            <html><head><title>채용 공고</title></head>
            <body><form id="form1"><input type="hidden" name="__VIEWSTATE" value="abc"/>
            <div><h2>담당 업무</h2><p>민원 시스템 백엔드 개발과 운영을 맡습니다.</p><h2>자격 요건</h2><p>Java 개발 경력 2년 이상</p></div>
            <button>지원하기</button></form></body></html>
        """.trimIndent()

        val text = extract(html)!!

        text shouldContain "민원 시스템 백엔드 개발과 운영을 맡습니다."
        text shouldContain "Java 개발 경력 2년 이상"
        text shouldNotContain "지원하기"
    }

    @Test
    fun `REQ-JD-01 경계 구조화된 설명이 50자보다 짧으면(한 줄 소개) 화면 본문을 대신 쓴다`() {
        val html = """
            <html><head><title>백엔드 개발자</title>
            <script type="application/ld+json">{"@type":"JobPosting","title":"백엔드 개발자","description":"함께 성장할 개발자를 찾습니다"}</script></head>
            <body><main><p>담당 업무: 주문과 결제 API를 설계하고 운영합니다. 자격 요건: Kotlin 경력 3년 이상, 장애 대응 경험.</p></main></body></html>
        """.trimIndent()

        val text = extract(html)!!

        text shouldContain "주문과 결제 API를 설계하고 운영합니다."
    }

    @Test
    fun `REQ-JD-01 글자가 거의 없는 페이지(로그인 화면, 스크립트로만 그리는 화면)는 본문이 없는 것으로 본다`() {
        extract("""<html><head><title>앱</title></head><body><div id="root"></div><script src="/app.js"></script></body></html>""").shouldBeNull()
    }

    @Test
    fun `REQ-JD-01 경계 읽은 본문이 10,000자를 넘으면 10,000자까지만 쓴다`() {
        val text = extract("<html><body><main><p>${"가".repeat(12_000)}</p></main></body></html>")!!

        text.codePointCount(0, text.length) shouldBe 10_000
    }

    @Test
    fun `REQ-JD-01 페이지의 문자 집합(EUC-KR 등)을 따라 읽는다`() {
        val html = """<html><head><meta charset="euc-kr"></head><body><main><p>${"사람인 공고 본문입니다. ".repeat(5)}</p></main></body></html>"""

        val text = extractor.extract(html.toByteArray(charset("EUC-KR")), "text/html", url)!!

        text shouldContain "사람인 공고 본문입니다."
    }
}
