package com.mockinterview.jobposting.infra

import com.mockinterview.jobposting.application.PostingFetchException
import com.mockinterview.jobposting.application.PostingFetchFailure
import org.springframework.boot.context.properties.ConfigurationProperties
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

/** 읽어 온 페이지. [finalUrl]은 넘겨주기(리다이렉트)를 따라간 뒤의 주소 */
class FetchedPage(val body: ByteArray, val contentType: String?, val finalUrl: URI)

/**
 * 공고 페이지를 HTTP로 읽는다 (REQ-JD-01, ADR-017). 사용자가 넣은 주소로 서버가 요청을 보내므로 내부망을 들여다보는 데
 * 쓰이지 않게 막는다(SSRF 방어).
 * - 루프백, 사설망, 링크 로컬(클라우드 메타데이터 169.254.169.254 포함) 같은 내부 주소로는 요청하지 않는다.
 *   로컬 실행과 테스트처럼 같은 컴퓨터의 페이지를 읽어야 할 때만 [Settings.allowPrivateHosts]로 끈다.
 * - 넘겨주기는 자동으로 따라가지 않고, 주소마다 다시 검사하며 [Settings.maxRedirects]번까지만 따라간다.
 * - HTML만 받고, 응답은 [Settings.maxBytes]까지만 읽는다.
 *
 * 남는 위험: 검사할 때와 실제 연결할 때 이름 풀이 결과가 달라지는 경우(DNS rebinding)는 막지 못한다. ADR-017에 적었다.
 */
class PostingPageFetcher(
    private val settings: Settings,
    private val resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
) {
    @ConfigurationProperties("app.job-posting.fetch")
    data class Settings(
        val timeout: Duration = Duration.ofSeconds(10),
        val maxBytes: Int = 2 * 1024 * 1024,
        val maxRedirects: Int = 3,
        val allowPrivateHosts: Boolean = false,
    )

    // HTTP/1.1로 고정한다. 기본값(HTTP/2)은 http 주소에 업그레이드 요청(Upgrade: h2c)을 붙이는데,
    // Next.js 같은 Node 서버는 이 요청의 연결을 끊어 버려 페이지를 읽지 못한다
    private val client: HttpClient = HttpClient.newBuilder()
        .version(HttpClient.Version.HTTP_1_1)
        .followRedirects(HttpClient.Redirect.NEVER)
        .connectTimeout(settings.timeout)
        .build()

    fun fetch(url: URI): FetchedPage {
        var current = url
        var redirects = 0
        while (true) {
            checkAllowed(current)
            val response = send(current)
            val status = response.statusCode()
            if (status in 300..399 && status != 304) {
                val location = response.headers().firstValue("Location").orElse(null)
                response.body().close()
                if (location == null) throw PostingFetchException(PostingFetchFailure.HTTP_ERROR, httpError(status))
                if (++redirects > settings.maxRedirects) throw PostingFetchException(PostingFetchFailure.TOO_MANY_REDIRECTS)
                current = next(current, location)
                continue
            }
            response.body().use { body ->
                if (status !in 200..299) throw PostingFetchException(PostingFetchFailure.HTTP_ERROR, httpError(status))
                val contentType = response.headers().firstValue("Content-Type").orElse(null)
                if (contentType != null && !isHtml(contentType)) throw PostingFetchException(PostingFetchFailure.NOT_HTML)
                val declared = response.headers().firstValueAsLong("Content-Length").orElse(-1)
                if (declared > settings.maxBytes) throw PostingFetchException(PostingFetchFailure.TOO_LARGE)
                val bytes = body.readNBytes(settings.maxBytes + 1)
                if (bytes.size > settings.maxBytes) throw PostingFetchException(PostingFetchFailure.TOO_LARGE)
                return FetchedPage(bytes, contentType, current)
            }
        }
    }

    /** 요청을 보내도 되는 주소인지 검사한다. 내부 주소면 [PostingFetchFailure.BLOCKED_HOST] */
    fun checkAllowed(url: URI) {
        if (url.scheme?.lowercase() !in setOf("http", "https") || url.host.isNullOrBlank()) {
            throw PostingFetchException(PostingFetchFailure.BLOCKED_HOST)
        }
        if (settings.allowPrivateHosts) return
        val addresses = try {
            resolve(url.host.removeSurrounding("[", "]"))
        } catch (_: UnknownHostException) {
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE, "공고 페이지의 주소를 찾지 못했습니다")
        }
        if (addresses.isEmpty() || addresses.any(::isInternal)) throw PostingFetchException(PostingFetchFailure.BLOCKED_HOST)
    }

    private fun send(url: URI): HttpResponse<java.io.InputStream> {
        val request = HttpRequest.newBuilder(url)
            .timeout(settings.timeout)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1")
            .header("Accept-Language", "ko-KR,ko;q=0.9,en;q=0.5")
            .GET()
            .build()
        return try {
            client.send(request, HttpResponse.BodyHandlers.ofInputStream())
        } catch (_: HttpTimeoutException) {
            throw PostingFetchException(PostingFetchFailure.TIMEOUT)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE).apply { initCause(e) }
        } catch (e: IOException) {
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE).apply { initCause(e) }
        } catch (e: IllegalArgumentException) {
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE).apply { initCause(e) }
        }
    }

    private fun next(current: URI, location: String): URI =
        try {
            current.resolve(location.trim())
        } catch (e: IllegalArgumentException) {
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE).apply { initCause(e) }
        }

    private fun httpError(status: Int) = "${PostingFetchFailure.HTTP_ERROR.message}(HTTP $status)"

    private fun isHtml(contentType: String): Boolean {
        val mime = contentType.substringBefore(';').trim().lowercase()
        return mime == "text/html" || mime == "application/xhtml+xml"
    }

    companion object {
        private const val USER_AGENT = "Mozilla/5.0 (compatible; MockInterviewPostingReader/1.0)"

        /** 공개 인터넷 주소가 아닌 곳: 루프백, 사설망, 링크 로컬, 멀티캐스트, 공유 주소(100.64.0.0/10), IPv6 고유 로컬(fc00::/7) 등 */
        fun isInternal(address: InetAddress): Boolean {
            if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
                address.isSiteLocalAddress || address.isMulticastAddress
            ) {
                return true
            }
            val b = address.address.map { it.toInt() and 0xff }
            return when (address) {
                is Inet4Address -> b[0] == 0 || // 0.0.0.0/8
                    (b[0] == 100 && b[1] in 64..127) || // 공유 주소(CGNAT)
                    (b[0] == 192 && b[1] == 0 && b[2] == 0) || // 192.0.0.0/24
                    (b[0] == 198 && b[1] in 18..19) || // 벤치마크용
                    b[0] >= 240 // 예약, 브로드캐스트
                is Inet6Address -> (b[0] and 0xfe) == 0xfc // 고유 로컬 fc00::/7
                else -> true
            }
        }
    }
}
