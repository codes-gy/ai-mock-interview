package com.mockinterview.jobposting.infra

import com.mockinterview.jobposting.application.PostingFetchException
import com.mockinterview.jobposting.application.PostingFetchFailure
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.springframework.boot.context.properties.ConfigurationProperties
import java.io.IOException
import java.io.InterruptedIOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Proxy
import java.net.URI
import java.net.UnknownHostException
import java.time.Duration
import java.util.concurrent.TimeUnit

/** 읽어 온 페이지. [finalUrl]은 넘겨주기(리다이렉트)를 따라간 뒤의 주소 */
class FetchedPage(val body: ByteArray, val contentType: String?, val finalUrl: URI)

/**
 * 공고 페이지를 HTTP로 읽는다 (REQ-JD-01, ADR-017). 사용자가 넣은 주소로 서버가 요청을 보내므로 내부망을 들여다보는 데
 * 쓰이지 않게 막는다(SSRF 방어).
 * - 루프백, 사설망, 링크 로컬(클라우드 메타데이터 169.254.169.254 포함) 같은 내부 주소로는 요청하지 않는다. IPv4를 품은 IPv6
 *   주소(NAT64, 6to4, IPv4 호환)는 품은 IPv4로 다시 검사하고, Teredo는 막는다.
 *   로컬 실행과 테스트처럼 같은 컴퓨터의 페이지를 읽어야 할 때만 [Settings.allowPrivateHosts]로 끈다.
 * - 넘겨주기는 자동으로 따라가지 않고, 주소마다 다시 검사하며 [Settings.maxRedirects]번까지만 따라간다.
 * - HTML만 받고, 응답은 [Settings.maxBytes]까지만 받는다.
 * - 연결과 응답 대기는 각각 [Settings.timeout], 넘겨주기와 본문 받기를 모두 합친 한 번의 읽기는 [Settings.totalTimeout] 안에 끝낸다.
 *   머리말만 빨리 보내고 본문을 아주 천천히 보내는 서버도 이 시간이 지나면 끊는다.
 * - 연결은 검사를 통과한 이름 풀이 결과로만 한다. 검사할 때와 연결할 때 결과가 달라지는 공격(DNS rebinding)도 막는다.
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
        val totalTimeout: Duration = Duration.ofSeconds(30),
    )

    /**
     * 연결할 IP는 이 이름 풀이로만 정한다. 검사한 결과를 OkHttp가 그대로 연결에 쓰므로, 검사한 뒤 이름 풀이가 바뀌어도(DNS rebinding)
     * 내부 주소로 가지 않는다.
     */
    private val checkedDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val addresses = resolve(hostname)
            if (addresses.isEmpty()) throw UnknownHostException(hostname)
            if (!settings.allowPrivateHosts && addresses.any(::isInternal)) throw BlockedHostException(hostname)
            return addresses
        }
    }

    // 넘겨주기는 fetch가 직접 따라간다. 프록시를 거치면 프록시가 이름을 풀어 검사를 우회하므로 쓰지 않는다
    private val client: OkHttpClient = OkHttpClient.Builder()
        .dns(checkedDns)
        .proxy(Proxy.NO_PROXY)
        .protocols(listOf(Protocol.HTTP_1_1))
        .followRedirects(false)
        .followSslRedirects(false)
        .connectTimeout(settings.timeout)
        .readTimeout(settings.timeout)
        .build()

    fun fetch(url: URI): FetchedPage {
        val deadline = System.nanoTime() + settings.totalTimeout.toNanos()
        var current = url
        var redirects = 0
        while (true) {
            val response = send(current, deadline)
            val status = response.status
            if (status in 300..399 && status != 304) {
                val location = response.location
                    ?: throw PostingFetchException(PostingFetchFailure.HTTP_ERROR, httpError(status))
                if (++redirects > settings.maxRedirects) throw PostingFetchException(PostingFetchFailure.TOO_MANY_REDIRECTS)
                current = next(current, location)
                continue
            }
            val body = response.body
            if (status !in 200..299) throw PostingFetchException(PostingFetchFailure.HTTP_ERROR, httpError(status))
            if (body is Body.NotHtml) throw PostingFetchException(PostingFetchFailure.NOT_HTML)
            if (body is Body.TooLarge) throw PostingFetchException(PostingFetchFailure.TOO_LARGE)
            return FetchedPage((body as Body.Bytes).bytes, response.contentType, current)
        }
    }

    /** 요청을 보내도 되는 주소인지 검사한다. 내부 주소면 [PostingFetchFailure.BLOCKED_HOST] */
    fun checkAllowed(url: URI) {
        if (!isWeb(url)) throw PostingFetchException(PostingFetchFailure.BLOCKED_HOST)
        if (settings.allowPrivateHosts) return
        val addresses = try {
            resolve(url.host.removeSurrounding("[", "]"))
        } catch (_: UnknownHostException) {
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE, "공고 페이지의 주소를 찾지 못했습니다")
        }
        if (addresses.isEmpty() || addresses.any(::isInternal)) throw PostingFetchException(PostingFetchFailure.BLOCKED_HOST)
    }

    private class Fetched(val status: Int, val location: String?, val contentType: String?, val body: Body)

    /** 이름 풀이 결과가 내부 주소라 연결하지 않았다. OkHttp의 [Dns]는 [UnknownHostException]만 던질 수 있다 */
    private class BlockedHostException(host: String) : UnknownHostException(host)

    /** 받은 본문. 받기 전에 머리말만 보고 거르는 경우(HTML 아님, 너무 큼)도 여기에 담는다 */
    private sealed interface Body {
        class Bytes(val bytes: ByteArray) : Body
        data object NotHtml : Body
        data object TooLarge : Body
        data object Skipped : Body
    }

    private fun send(url: URI, deadline: Long): Fetched {
        val remaining = deadline - System.nanoTime()
        if (remaining <= 0) throw PostingFetchException(PostingFetchFailure.TIMEOUT)
        if (!isWeb(url)) throw PostingFetchException(PostingFetchFailure.BLOCKED_HOST) // 넘겨준 주소가 http, https가 아님
        val request = try {
            Request.Builder().url(url.toString())
                .header("User-Agent", USER_AGENT)
                .header("Accept", "text/html,application/xhtml+xml;q=0.9,*/*;q=0.1")
                .header("Accept-Language", "ko-KR,ko;q=0.9,en;q=0.5")
                .build()
        } catch (e: IllegalArgumentException) {
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE).apply { initCause(e) }
        }
        // OkHttp는 IP로 적은 호스트에는 [Dns]를 부르지 않으므로 연결할 호스트(request.url)를 먼저 검사한다. 이름은 연결할 때 checkedDns가 다시 검사한다
        checkAllowed(request.url.toUri())
        val call = client.newCall(request).apply { timeout().timeout(remaining, TimeUnit.NANOSECONDS) }
        return try {
            call.execute().use { Fetched(it.code, it.header("Location"), it.header("Content-Type"), bodyOf(it)) }
        } catch (e: BlockedHostException) {
            throw PostingFetchException(PostingFetchFailure.BLOCKED_HOST).apply { initCause(e) }
        } catch (e: InterruptedIOException) {
            throw PostingFetchException(PostingFetchFailure.TIMEOUT).apply { initCause(e) }
        } catch (e: IOException) {
            throw PostingFetchException(PostingFetchFailure.UNREACHABLE).apply { initCause(e) }
        }
    }

    /** 머리말을 보고 본문을 어떻게 받을지 고른다. 성공 응답의 HTML만 [Settings.maxBytes]까지 받고 나머지는 버린다 */
    private fun bodyOf(response: Response): Body {
        if (response.code !in 200..299) return Body.Skipped
        val contentType = response.header("Content-Type")
        if (contentType != null && !isHtml(contentType)) return Body.NotHtml
        val body = response.body ?: return Body.Bytes(ByteArray(0))
        if (body.contentLength() > settings.maxBytes) return Body.TooLarge
        // 압축을 푼 크기로 센다. 한도보다 1바이트 더 읽어 보고 넘으면 멈춘다
        val bytes = body.byteStream().readNBytes(settings.maxBytes + 1)
        return if (bytes.size > settings.maxBytes) Body.TooLarge else Body.Bytes(bytes)
    }

    private fun isWeb(url: URI) = url.scheme?.lowercase() in setOf("http", "https") && !url.host.isNullOrBlank()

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

        /**
         * 공개 인터넷 주소가 아닌 곳: 루프백, 사설망, 링크 로컬, 멀티캐스트, 공유 주소(100.64.0.0/10), IPv6 고유 로컬(fc00::/7) 등.
         * IPv4를 품은 IPv6(NAT64 64:ff9b::/96, 6to4 2002::/16, IPv4 호환 ::a.b.c.d)는 품은 IPv4로 다시 검사하고,
         * 품은 주소를 알기 어려운 Teredo(2001::/32)는 내부 주소로 본다.
         */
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
                is Inet6Address -> isInternalV6(b)
                else -> true
            }
        }

        private fun isInternalV6(b: List<Int>): Boolean {
            if ((b[0] and 0xfe) == 0xfc) return true // 고유 로컬 fc00::/7
            if (b[0] == 0x20 && b[1] == 0x01 && b[2] == 0 && b[3] == 0) return true // Teredo 2001::/32
            val embedded = when {
                b[0] == 0x00 && b[1] == 0x64 && b[2] == 0xff && b[3] == 0x9b && b.subList(4, 12).all { it == 0 } -> b.subList(12, 16) // NAT64
                b[0] == 0x20 && b[1] == 0x02 -> b.subList(2, 6) // 6to4
                b.subList(0, 12).all { it == 0 } -> b.subList(12, 16) // IPv4 호환 ::a.b.c.d
                else -> return false
            }
            return isInternal(InetAddress.getByAddress(embedded.map { it.toByte() }.toByteArray()))
        }
    }
}
