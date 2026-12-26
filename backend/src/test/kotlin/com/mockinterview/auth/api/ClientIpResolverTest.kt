package com.mockinterview.auth.api

import io.kotest.assertions.throwables.shouldNotThrowAny
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.springframework.mock.web.MockHttpServletRequest

/** REQ-AUTH-06 접속자 IP. 비밀 값이 맞는 프록시(Vercel의 Next.js)가 알려 준 값만 믿는다 */
class ClientIpResolverTest {
    private val secret = "test-proxy-secret-test-proxy-secret"
    private val resolver = ClientIpResolver(secret)

    private fun request(vararg headers: Pair<String, String>) = MockHttpServletRequest().apply {
        remoteAddr = "10.1.2.3"
        headers.forEach { (k, v) -> addHeader(k, v) }
    }

    @Test
    fun `REQ-AUTH-06 비밀 값이 맞으면 프록시가 알려 준 IP를 쓴다`() {
        resolver.resolve(request("X-Proxy-Secret" to secret, "X-Client-IP" to "203.0.113.7", "X-Forwarded-For" to "198.51.100.1")) shouldBe "203.0.113.7"
    }

    @Test
    fun `REQ-AUTH-06 비밀 값이 틀리거나 없으면 알려 준 IP를 무시하고 라우터가 붙인 마지막 값을 쓴다`() {
        resolver.resolve(request("X-Proxy-Secret" to "wrong", "X-Client-IP" to "203.0.113.7", "X-Forwarded-For" to "1.1.1.1, 198.51.100.1")) shouldBe "198.51.100.1"
        resolver.resolve(request("X-Client-IP" to "203.0.113.7", "X-Forwarded-For" to "198.51.100.1")) shouldBe "198.51.100.1"
    }

    @Test
    fun `REQ-AUTH-06 비밀 값이 없거나 32자보다 짧으면 시작할 때 실패한다`() {
        listOf("", " ".repeat(32), "a".repeat(31)).forEach { short ->
            shouldThrow<IllegalStateException> { ClientIpResolver(short) }.message shouldContain "PROXY_SECRET"
        }
        shouldNotThrowAny { ClientIpResolver("a".repeat(32)) }
    }

    @Test
    fun `REQ-AUTH-06 설정한 비밀 값 앞뒤에 공백이나 줄바꿈이 섞여도 같은 값으로 본다`() {
        ClientIpResolver(" $secret\n").resolve(request("X-Proxy-Secret" to secret, "X-Client-IP" to "203.0.113.7")) shouldBe "203.0.113.7"
    }

    @Test
    fun `REQ-AUTH-06 빈 비밀 값을 보내면 믿지 않는다`() {
        resolver.resolve(request("X-Proxy-Secret" to "", "X-Client-IP" to "203.0.113.7")) shouldBe "10.1.2.3"
    }

    @Test
    fun `REQ-AUTH-06 비밀 값이 맞아도 IP 형식이 아니면 쓰지 않는다`() {
        resolver.resolve(request("X-Proxy-Secret" to secret, "X-Client-IP" to "not-an-ip")) shouldBe "10.1.2.3"
    }

    @Test
    fun `REQ-AUTH-06 머리말이 없으면 연결한 주소를 쓴다`() {
        resolver.resolve(request()) shouldBe "10.1.2.3"
    }

    @ParameterizedTest
    @CsvSource(
        "2001:db8:1:2:aaaa::1, 2001:db8:1:2::/64",
        "2001:0db8:0001:0002:bbbb:cccc:dddd:eeee, 2001:db8:1:2::/64",
        "::ffff:203.0.113.7, 203.0.113.7",
    )
    fun `REQ-AUTH-06 IPv6는 한 사람이 받는 범위(앞 64비트)로 묶고, IPv4를 담은 주소는 IPv4로 본다`(address: String, expected: String) {
        resolver.resolve(request("X-Proxy-Secret" to secret, "X-Client-IP" to address)) shouldBe expected
    }
}
