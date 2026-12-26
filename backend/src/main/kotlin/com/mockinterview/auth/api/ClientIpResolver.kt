package com.mockinterview.auth.api

import jakarta.servlet.http.HttpServletRequest
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.security.MessageDigest

/**
 * 접속자 IP를 정한다 (REQ-AUTH-06).
 *
 * 브라우저 요청은 Vercel(Next.js)을 거쳐 오므로 서버에는 Vercel의 주소가 보인다. Next.js의 `proxy.ts`가 접속자 IP를
 * `X-Client-IP`에, 양쪽만 아는 비밀 값을 `X-Proxy-Secret`에 넣어 보내고, 비밀 값이 맞을 때만 그 IP를 믿는다.
 * 서버 주소로 직접 온 요청은 Heroku 라우터가 `X-Forwarded-For` 끝에 붙인 실제 연결 주소를 쓴다(앞쪽 값은 보낸 사람이 꾸밀 수 있다).
 */
@Component
class ClientIpResolver(@Value("\${app.auth-throttle.proxy-secret:}") configuredSecret: String) {
    // HTTP 머리말로 오는 값은 앞뒤 공백이 잘리므로 설정 값도 잘라 비교한다
    private val proxySecret = configuredSecret.trim()

    init {
        // 없으면 모든 접속자가 Vercel 주소 하나로 묶여 가입이 막히고 남의 로그인을 막을 수 있으므로 시작하지 않는다
        check(proxySecret.length >= MIN_SECRET_LENGTH) {
            "PROXY_SECRET은 ${MIN_SECRET_LENGTH}자 이상이어야 합니다. 백엔드와 프론트에 같은 값을 설정하세요"
        }
    }

    fun resolve(request: HttpServletRequest): String {
        val fromProxy = request.getHeader("X-Client-IP")?.takeIf { trusts(request.getHeader("X-Proxy-Secret")) }
        val fromRouter = request.getHeaders("X-Forwarded-For").toList().lastOrNull()?.substringAfterLast(',')
        return listOfNotNull(fromProxy, fromRouter).firstNotNullOfOrNull(::normalize) ?: normalize(request.remoteAddr) ?: request.remoteAddr
    }

    private fun trusts(sent: String?): Boolean =
        sent != null && MessageDigest.isEqual(sent.toByteArray(), proxySecret.toByteArray())

    /** IP 글자가 아니면 null. IPv6는 한 사람이 보통 앞 64비트를 통째로 받으므로 그 범위로 묶는다 */
    private fun normalize(raw: String): String? {
        val text = raw.trim()
        // 이름 풀이가 일어나지 않게 IP 글자만 넘긴다
        if (!IPV4.matches(text) && !(text.contains(':') && IPV6_CHARS.matches(text))) return null
        return when (val address = runCatching { InetAddress.getByName(text) }.getOrNull()) {
            is Inet4Address -> address.hostAddress
            is Inet6Address -> (0 until 4).joinToString(":", postfix = "::/64") { i ->
                Integer.toHexString(((address.address[i * 2].toInt() and 0xff) shl 8) or (address.address[i * 2 + 1].toInt() and 0xff))
            }
            else -> null
        }
    }

    private companion object {
        const val MIN_SECRET_LENGTH = 32
        val IPV4 = Regex("""\d{1,3}(\.\d{1,3}){3}""")
        val IPV6_CHARS = Regex("""[0-9A-Fa-f:.]{2,45}""")
    }
}
