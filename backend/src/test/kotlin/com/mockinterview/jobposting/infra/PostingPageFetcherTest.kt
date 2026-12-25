package com.mockinterview.jobposting.infra

import com.mockinterview.jobposting.application.PostingFetchException
import com.mockinterview.jobposting.application.PostingFetchFailure
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.comparables.shouldBeLessThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger

/**
 * REQ-JD-01 공고 페이지 읽기. 실제 인터넷 대신 이 테스트가 띄운 로컬 HTTP 서버를 읽는다.
 * 로컬 서버는 내부 주소라서 내부 주소 차단을 끈 설정으로 읽고, 차단은 따로 확인한다.
 */
class PostingPageFetcherTest {

    private val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply { start() }
    private val hits = AtomicInteger()
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @AfterEach
    fun stop() = server.stop(0)

    private fun route(path: String, status: Int = 200, type: String = "text/html; charset=utf-8", headers: Map<String, String> = emptyMap(), body: ByteArray = "<html><body>공고</body></html>".toByteArray()) {
        server.createContext(path) { ex ->
            hits.incrementAndGet()
            headers.forEach { (k, v) -> ex.responseHeaders.add(k, v) }
            ex.responseHeaders.add("Content-Type", type)
            ex.sendResponseHeaders(status, if (body.isEmpty()) -1 else body.size.toLong())
            if (body.isNotEmpty()) ex.responseBody.use { it.write(body) }
            ex.close()
        }
    }

    private fun fetcher(allowPrivate: Boolean = true, maxBytes: Int = 2 * 1024 * 1024, timeout: Duration = Duration.ofSeconds(5)) =
        PostingPageFetcher(PostingPageFetcher.Settings(timeout = timeout, maxBytes = maxBytes, maxRedirects = 3, allowPrivateHosts = allowPrivate))

    @Test
    fun `REQ-JD-01 HTML 공고 페이지를 읽고 응답 본문과 최종 주소를 돌려준다`() {
        route("/job", body = "<html><body>백엔드 개발자</body></html>".toByteArray())

        val page = fetcher().fetch(URI("$base/job"))

        String(page.body) shouldContain "백엔드 개발자"
        page.finalUrl shouldBe URI("$base/job")
        page.contentType shouldContain "text/html"
    }

    @Test
    fun `REQ-JD-01 HTTP 업그레이드 요청(Upgrade h2c)을 붙이지 않는다 (Next js 같은 Node 서버는 이 요청을 끊는다)`() {
        server.createContext("/node") { ex ->
            val upgrade = ex.requestHeaders.getFirst("Upgrade")
            val body = "<html><body>${upgrade ?: "업그레이드 없음"}</body></html>".toByteArray()
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(if (upgrade == null) 200 else 400, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        String(fetcher().fetch(URI("$base/node")).body) shouldContain "업그레이드 없음"
    }

    @Test
    fun `REQ-JD-01 넘겨주기(리다이렉트)를 3번까지 따라가고, 넘으면 실패한다`() {
        route("/r1", status = 302, headers = mapOf("Location" to "/r2"), body = ByteArray(0))
        route("/r2", status = 301, headers = mapOf("Location" to "$base/job"), body = ByteArray(0))
        route("/job")
        fetcher().fetch(URI("$base/r1")).finalUrl shouldBe URI("$base/job")

        (1..4).forEach { route("/loop$it", status = 302, headers = mapOf("Location" to "/loop${it + 1}"), body = ByteArray(0)) }
        route("/loop5")
        shouldThrow<PostingFetchException> { fetcher().fetch(URI("$base/loop1")) }.failure shouldBe PostingFetchFailure.TOO_MANY_REDIRECTS
    }

    @Test
    fun `REQ-JD-01 페이지가 오류로 응답하면 상태 코드를 알려 준다`() {
        route("/gone", status = 404)

        shouldThrow<PostingFetchException> { fetcher().fetch(URI("$base/gone")) }.also {
            it.failure shouldBe PostingFetchFailure.HTTP_ERROR
            it.message!! shouldContain "404"
        }
    }

    @Test
    fun `REQ-JD-01 웹 페이지(HTML)가 아니면 읽지 않는다`() {
        route("/image", type = "image/png", body = byteArrayOf(1, 2, 3))

        shouldThrow<PostingFetchException> { fetcher().fetch(URI("$base/image")) }.failure shouldBe PostingFetchFailure.NOT_HTML
    }

    @Test
    fun `REQ-JD-01 경계 응답이 크기 한도를 넘으면 읽기를 멈추고 실패한다`() {
        route("/big", body = ByteArray(2_000) { 'a'.code.toByte() })

        fetcher(maxBytes = 2_000).fetch(URI("$base/big")).body.size shouldBe 2_000
        shouldThrow<PostingFetchException> { fetcher(maxBytes = 1_999).fetch(URI("$base/big")) }.failure shouldBe PostingFetchFailure.TOO_LARGE
    }

    @Test
    fun `REQ-JD-01 응답이 늦으면 시간 초과로 실패한다`() {
        server.createContext("/slow") { ex ->
            Thread.sleep(1_500)
            ex.sendResponseHeaders(200, -1)
            ex.close()
        }

        shouldThrow<PostingFetchException> { fetcher(timeout = Duration.ofMillis(300)).fetch(URI("$base/slow")) }.failure shouldBe PostingFetchFailure.TIMEOUT
    }

    @Test
    fun `REQ-JD-01 보안 머리말은 바로 오고 본문을 아주 천천히 보내도 전체 제한 시간이 지나면 끊는다`() {
        server.createContext("/trickle") { ex ->
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, 0)
            runCatching {
                ex.responseBody.use { out ->
                    repeat(40) {
                        out.write('a'.code)
                        out.flush()
                        Thread.sleep(100)
                    }
                }
            }
        }
        val fetcher = PostingPageFetcher(PostingPageFetcher.Settings(timeout = Duration.ofSeconds(2), totalTimeout = Duration.ofMillis(800), allowPrivateHosts = true))

        val started = System.nanoTime()
        shouldThrow<PostingFetchException> { fetcher.fetch(URI("$base/trickle")) }.failure shouldBe PostingFetchFailure.TIMEOUT
        Duration.ofNanos(System.nanoTime() - started) shouldBeLessThan Duration.ofSeconds(3)
    }

    @Test
    fun `REQ-JD-01 보안 내부 주소 차단이 켜져 있으면 로컬 서버에 요청을 보내지 않는다`() {
        route("/job")

        shouldThrow<PostingFetchException> { fetcher(allowPrivate = false).fetch(URI("$base/job")) }.failure shouldBe PostingFetchFailure.BLOCKED_HOST
        hits.get() shouldBe 0
    }

    @Test
    fun `REQ-JD-01 보안 공개 주소로 넘겨준 뒤 내부 주소로 다시 넘겨주는 것도 막는다`() {
        // 넘겨줄 때마다 주소를 다시 검사한다. 여기서는 첫 주소를 공개 주소로 보이게 하려고 이름 풀이를 바꾼다
        val resolver = { host: String -> if (host == "public.example") listOf(InetAddress.getByName("93.184.216.34")) else InetAddress.getAllByName(host).toList() }
        val guarded = PostingPageFetcher(PostingPageFetcher.Settings(Duration.ofSeconds(5), 2 * 1024 * 1024, 3, allowPrivateHosts = false), resolver)

        shouldThrow<PostingFetchException> { guarded.checkAllowed(URI("http://127.0.0.1:${server.address.port}/job")) }.failure shouldBe PostingFetchFailure.BLOCKED_HOST
        guarded.checkAllowed(URI("http://public.example/job")) // 공개 주소는 통과
    }

    @Test
    fun `REQ-JD-01 보안 검사할 때 공개 주소였다가 연결할 때 내부 주소로 바뀌면 연결하지 않는다 (DNS rebinding)`() {
        route("/job")
        val lookups = AtomicInteger()
        // 첫 이름 풀이는 공개 주소, 그다음부터는 이 테스트의 로컬 서버
        val rebinding = { _: String -> listOf(InetAddress.getByName(if (lookups.incrementAndGet() == 1) "93.184.216.34" else "127.0.0.1")) }
        val guarded = PostingPageFetcher(PostingPageFetcher.Settings(timeout = Duration.ofSeconds(2), allowPrivateHosts = false), rebinding)

        shouldThrow<PostingFetchException> { guarded.fetch(URI("http://rebind.example:${server.address.port}/job")) }.failure shouldBe PostingFetchFailure.BLOCKED_HOST
        hits.get() shouldBe 0
        lookups.get() shouldBe 2 // 첫 검사는 통과했고, 연결할 때의 이름 풀이에서 막혔다
    }

    @Test
    fun `REQ-JD-01 보안 http가 아닌 주소로 넘겨주면 따라가지 않는다`() {
        route("/to-file", status = 302, headers = mapOf("Location" to "file:///etc/passwd"), body = ByteArray(0))

        shouldThrow<PostingFetchException> { fetcher().fetch(URI("$base/to-file")) }.failure shouldBe PostingFetchFailure.BLOCKED_HOST
    }

    @Test
    fun `REQ-JD-01 보안 공개 주소와 내부 주소가 섞인 이름은 막는다`() {
        route("/job")
        val mixed = { _: String -> listOf(InetAddress.getByName("93.184.216.34"), InetAddress.getByName("127.0.0.1")) }
        val guarded = PostingPageFetcher(PostingPageFetcher.Settings(timeout = Duration.ofSeconds(2), allowPrivateHosts = false), mixed)

        shouldThrow<PostingFetchException> { guarded.fetch(URI("http://mixed.example:${server.address.port}/job")) }.failure shouldBe PostingFetchFailure.BLOCKED_HOST
        hits.get() shouldBe 0
    }

    @Test
    fun `REQ-JD-01 보안 연결은 우리가 검사한 이름 풀이 결과로만 한다`() {
        route("/job")
        // 실제로는 없는 이름이라 시스템 이름 풀이를 쓰면 실패한다
        val fetcher = PostingPageFetcher(PostingPageFetcher.Settings(allowPrivateHosts = true)) { listOf(InetAddress.getByName("127.0.0.1")) }

        fetcher.fetch(URI("http://jobs.invalid:${server.address.port}/job")).finalUrl.host shouldBe "jobs.invalid"
        hits.get() shouldBe 1
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "127.0.0.1", "10.0.0.5", "172.16.3.4", "192.168.0.10", "169.254.169.254", "0.0.0.0", "100.64.0.1", "::1", "fc00::1", "fe80::1", "224.0.0.1",
            // IPv4를 품은 IPv6: NAT64(64:ff9b::/96), 6to4(2002::/16), IPv4 호환(::a.b.c.d), Teredo(2001::/32)
            "64:ff9b::a9fe:a9fe", "64:ff9b::7f00:1", "2002:a9fe:a9fe::1", "2002:c0a8:1::1", "::a9fe:a9fe", "2001:0:4136:e378:8000:63bf:3fff:fdd2",
        ],
    )
    fun `REQ-JD-01 보안 루프백, 사설망, 링크 로컬(클라우드 메타데이터), 멀티캐스트 주소는 내부 주소다`(address: String) {
        PostingPageFetcher.isInternal(InetAddress.getByName(address)) shouldBe true
    }

    @ParameterizedTest
    @ValueSource(strings = ["8.8.8.8", "93.184.216.34", "2606:4700:4700::1111", "64:ff9b::808:808", "2002:808:808::1"])
    fun `REQ-JD-01 보안 공개 주소는 내부 주소가 아니다`(address: String) {
        PostingPageFetcher.isInternal(InetAddress.getByName(address)) shouldBe false
    }
}
