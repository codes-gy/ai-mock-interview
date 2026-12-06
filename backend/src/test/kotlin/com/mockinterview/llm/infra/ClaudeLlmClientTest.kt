package com.mockinterview.llm.infra

import com.mockinterview.llm.application.InMemoryRecorder
import com.mockinterview.llm.application.LlmCallContext
import com.mockinterview.llm.application.LlmClientException
import com.mockinterview.llm.application.LlmClientSelector
import com.mockinterview.llm.application.LlmEffort
import com.mockinterview.llm.application.LlmGateway
import com.mockinterview.llm.application.LlmProperties
import com.mockinterview.llm.application.LlmRequest
import com.mockinterview.llm.application.RecordingSleeper
import com.mockinterview.llm.application.task.AnswerScoringTask
import com.mockinterview.llm.application.task.FollowUpQuestionInput
import com.mockinterview.llm.application.task.FollowUpQuestionTask
import com.mockinterview.llm.application.task.LlmTaskType
import com.mockinterview.llm.application.validScoringJson
import com.mockinterview.llm.domain.LlmErrorType
import com.mockinterview.llm.infra.fake.FakeLlmClient
import com.mockinterview.support.MutableClock
import com.sun.net.httpserver.HttpServer
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.InetSocketAddress
import java.time.Duration
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors

/**
 * 실제 Claude 클라이언트를 **실제 API 대신 로컬 가짜 HTTP 서버**에 붙여 검증한다 (비용 0원).
 * 요청 형식(모델, effort, 구조화된 출력, 폴백)과 오류 매핑(429/5xx/4xx/타임아웃/거절/잘림)을 확인한다.
 */
class ClaudeLlmClientTest {

    private val json = JsonMapper.builder().build()
    private val server = FakeAnthropicServer()

    @AfterEach
    fun stop() = server.stop()

    private fun client(timeout: Duration = Duration.ofSeconds(5)) =
        ClaudeLlmClient(apiKey = "sk-ant-api03-test-not-a-real-key", model = "claude-opus-5-5", timeout = timeout, baseUrl = server.url)

    private val request = LlmRequest(
        task = LlmTaskType.ANSWER_SCORING,
        promptVersion = "v1",
        systemPrompt = "시스템 지시",
        userPrompt = "<data name=\"qa_1\">답변</data>",
        outputSchema = AnswerScoringTask.outputSchema.toJsonSchema(),
        effort = LlmEffort.MEDIUM,
        maxTokens = 16000,
    )

    private fun message(text: String, stopReason: String = "end_turn", input: Int = 12, output: Int = 34) = json.writeValueAsString(
        mapOf(
            "id" to "msg_test", "type" to "message", "role" to "assistant", "model" to "claude-opus-5-5",
            "content" to listOf(mapOf("type" to "text", "text" to text)),
            "stop_reason" to stopReason, "stop_sequence" to null,
            "usage" to mapOf("input_tokens" to input, "output_tokens" to output),
        ),
    )

    private fun error(type: String) = """{"type":"error","error":{"type":"$type","message":"test"}}"""

    @Test
    fun `REQ-LLM-01 요청에 모델, 명시적 effort, 구조화된 출력 스키마, 서버 측 폴백을 담는다`() {
        server.enqueue(200, message(validScoringJson()))

        client().complete(request)

        val received = server.requests.single()
        received.path shouldContain "/v1/messages"
        // 키를 어느 헤더로 보낼지는 SDK가 정한다 (3.x는 Authorization: Bearer). 키가 실려 가는지만 확인한다
        listOfNotNull(received.headers["x-api-key"], received.headers["authorization"]).joinToString() shouldContain "sk-ant-api03-test-not-a-real-key"
        received.headers["anthropic-beta"]!! shouldContain "server-side-fallback-2026-07-01"
        val body: JsonNode = json.readTree(received.body)
        body.get("model").stringValue() shouldBe "claude-opus-5-5"
        body.get("max_tokens").intValue() shouldBe 16000
        body.get("system").stringValue() shouldBe "시스템 지시"
        body.get("messages").get(0).get("role").stringValue() shouldBe "user"
        body.get("output_config").get("effort").stringValue() shouldBe "medium"
        body.get("output_config").get("format").get("type").stringValue() shouldBe "json_schema"
        body.get("output_config").get("format").get("schema") shouldBe json.valueToTree<JsonNode>(AnswerScoringTask.outputSchema.toJsonSchema())
        body.get("fallbacks").stringValue() shouldBe "default"
        // 이 모델에서 400이 되는 설정은 보내지 않는다
        body.has("thinking") shouldBe false
        body.has("tool_choice") shouldBe false
        body.has("temperature") shouldBe false
    }

    @Test
    fun `REQ-LLM-01 응답 텍스트와 토큰 수를 돌려준다`() {
        server.enqueue(200, message("{\"question\":\"좋아요\"}", input = 120, output = 45))

        val response = client().complete(request)

        response.text shouldBe "{\"question\":\"좋아요\"}"
        response.inputTokens shouldBe 120
        response.outputTokens shouldBe 45
        response.model shouldBe "claude-opus-5-5"
    }

    @ParameterizedTest
    @CsvSource(
        "429, rate_limit_error, RATE_LIMITED",
        "500, api_error, SERVER_ERROR",
        "503, api_error, SERVER_ERROR",
        "529, overloaded_error, SERVER_ERROR",
        "400, invalid_request_error, CLIENT_ERROR",
        "401, authentication_error, CLIENT_ERROR",
        "404, not_found_error, CLIENT_ERROR",
    )
    fun `REQ-LLM-02 HTTP 오류를 분류하고 SDK는 스스로 재시도하지 않는다`(status: Int, type: String, expected: LlmErrorType) {
        repeat(3) { server.enqueue(status, error(type)) }

        shouldThrow<LlmClientException> { client().complete(request) }.type shouldBe expected

        server.requests shouldHaveSize 1
    }

    @Test
    fun `REQ-LLM-02 호출당 타임아웃을 넘기면 TIMEOUT으로 분류한다`() {
        server.enqueue(200, message("{}"), delayMillis = 3_000)

        shouldThrow<LlmClientException> { client(timeout = Duration.ofMillis(300)).complete(request) }.type shouldBe LlmErrorType.TIMEOUT

        server.requests shouldHaveSize 1
    }

    @Test
    fun `REQ-LLM-02 요청에 실린 작업별 타임아웃이 클라이언트 기본값보다 우선한다`() {
        server.enqueue(200, message("{}"), delayMillis = 3_000)

        shouldThrow<LlmClientException> {
            client(timeout = Duration.ofSeconds(5)).complete(request.copy(timeout = Duration.ofMillis(300)))
        }.type shouldBe LlmErrorType.TIMEOUT
    }

    @Test
    fun `REQ-LLM-02 작업별 타임아웃이 기본값보다 길면 그만큼 기다려 응답을 받는다`() {
        server.enqueue(200, message("""{"ok":true}"""), delayMillis = 800)

        client(timeout = Duration.ofMillis(300)).complete(request.copy(timeout = Duration.ofSeconds(5))).text shouldContain "ok"
    }

    @Test
    fun `REQ-LLM-02 실제 클라이언트의 재시도는 게이트웨이가 한 곳에서 한다 (500 두 번 뒤 성공 = 요청 3번)`() {
        server.enqueue(500, error("api_error"))
        server.enqueue(500, error("api_error"))
        server.enqueue(200, message("{\"question\":\"꼬리 질문입니다\"}"))
        val gateway = LlmGateway(
            LlmProperties(), LlmClientSelector(FakeLlmClient(json), client()), emptyList(), emptyList(),
            InMemoryRecorder(), MutableClock(), json, RecordingSleeper(),
        )

        val output = gateway.execute(FollowUpQuestionTask, FollowUpQuestionInput("문제 해결", "질문", "답변"), LlmCallContext(1L))

        output.question shouldBe "꼬리 질문입니다"
        server.requests shouldHaveSize 3
    }

    @Test
    fun `REQ-LLM-02 거절(refusal)은 재시도하지 않는 실패로 분류하고 과금 토큰을 남긴다`() {
        server.enqueue(200, message("", stopReason = "refusal", input = 50, output = 0))

        val e = shouldThrow<LlmClientException> { client().complete(request) }

        e.type shouldBe LlmErrorType.REFUSAL
        e.type.transient shouldBe false
        e.inputTokens shouldBe 50
    }

    @Test
    fun `REQ-LLM-02 max_tokens로 잘린 응답은 실패로 분류한다`() {
        server.enqueue(200, message("{\"scores\": [", stopReason = "max_tokens"))

        shouldThrow<LlmClientException> { client().complete(request) }.type shouldBe LlmErrorType.TRUNCATED
    }

    @Test
    fun `REQ-LLM-02 연결할 수 없으면 일시적 네트워크 오류로 분류한다`() {
        val url = server.url
        server.stop()

        val e = shouldThrow<LlmClientException> {
            ClaudeLlmClient("sk-ant-api03-test-not-a-real-key", "claude-opus-5-5", Duration.ofSeconds(2), url).complete(request)
        }
        (e.type == LlmErrorType.NETWORK_ERROR || e.type == LlmErrorType.TIMEOUT) shouldBe true
        e.type.transient shouldBe true
    }

    /** Anthropic Messages API 흉내를 내는 로컬 HTTP 서버. 받은 요청을 기록하고 준비한 응답을 순서대로 준다. */
    private class FakeAnthropicServer {
        data class Received(val path: String, val headers: Map<String, String>, val body: String)
        private data class Planned(val status: Int, val body: String, val delayMillis: Long)

        private val planned = ConcurrentLinkedQueue<Planned>()
        val requests = ConcurrentLinkedQueue<Received>()
        private val executor = Executors.newCachedThreadPool { r -> Thread(r).apply { isDaemon = true } }
        private val http: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = this@FakeAnthropicServer.executor
            createContext("/") { exchange ->
                val body = exchange.requestBody.readAllBytes().toString(Charsets.UTF_8)
                requests += Received(
                    exchange.requestURI.toString(),
                    exchange.requestHeaders.mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(",") },
                    body,
                )
                val reply = planned.poll() ?: Planned(500, """{"type":"error","error":{"type":"api_error","message":"no plan"}}""", 0)
                if (reply.delayMillis > 0) Thread.sleep(reply.delayMillis)
                val bytes = reply.body.toByteArray()
                exchange.responseHeaders.add("Content-Type", "application/json")
                exchange.sendResponseHeaders(reply.status, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            start()
        }
        val url = "http://127.0.0.1:${http.address.port}"

        fun enqueue(status: Int, body: String, delayMillis: Long = 0) {
            planned += Planned(status, body, delayMillis)
        }

        fun stop() {
            http.stop(0)
            executor.shutdownNow()
        }
    }
}
