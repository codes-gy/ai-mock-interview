package com.mockinterview.privacy

import com.mockinterview.privacy.application.PurgeService
import com.mockinterview.privacy.application.PurgeTrigger
import com.mockinterview.resume.domain.Resume
import com.mockinterview.resume.infra.TestPdfs
import com.mockinterview.support.AuthSupport.ADMIN_EMAIL
import com.mockinterview.support.AuthSupport.Session
import com.mockinterview.support.AuthSupport.login
import com.mockinterview.support.AuthSupport.session
import com.mockinterview.support.AuthSupport.signup
import com.mockinterview.support.AuthSupport.signupSession
import com.mockinterview.support.IntegrationTest
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.post
import tools.jackson.databind.json.JsonMapper
import java.time.Duration
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** REQ-RET-01, 04, 05 이력서 원본 파기. 시각은 MutableClock으로 옮긴다 (ADR-007) */
class ResumePurgeIntegrationTest : IntegrationTest() {

    @Autowired lateinit var purge: PurgeService
    @Autowired lateinit var jsonMapper: JsonMapper

    // 형식만 맞춘 가짜 개인정보
    private val phone = "010-2345-6789"
    private val original = "이름: 박민수\n연락처 $phone\n경력: 결제 시스템 개편"

    private fun upload(session: Session, text: String? = original, pdf: ByteArray? = null): Long {
        val response = mockMvc.multipart("/api/resumes") {
            cookie(session.accessCookie)
            // 이력서는 PDF로만 받는다(ADR-016). 글은 그 문장을 담은 한글 PDF로 올린다
            (pdf ?: text?.let { TestPdfs.korean(it) })?.let { file(MockMultipartFile("file", "resume.pdf", "application/pdf", it)) }
        }.andReturn().response
        check(response.status == 202) { "업로드 실패: ${response.status} ${response.contentAsString}" }
        return jsonMapper.readTree(response.contentAsString)["id"].longValue()
    }

    /** 시계를 30일쯤 옮기면 액세스, 리프레시 토큰이 모두 만료되므로 다시 로그인한다 */
    private fun relogin(email: String): Session = mockMvc.login(email).also { check(it.status == 200) }.session()

    private fun originalsCount(resumeId: Long) =
        jdbc.queryForObject("SELECT COUNT(*) FROM resume_originals WHERE resume_id = ?", Int::class.java, resumeId)!!

    private fun runs() = jdbc.queryForList("SELECT target_count, deleted_count, trigger FROM purge_runs ORDER BY id")

    // ── REQ-RET-01 30일 경계 ─────────────────────────────────────────

    @Test
    fun `REQ-RET-01 경계 업로드 후 29일 23시 59분 59초에는 원본이 남고 30일 정각에 지워진다`() {
        val user = mockMvc.signupSession("boundary@example.com")
        val id = upload(user)

        clock.advance(Duration.ofDays(30).minusSeconds(1))
        purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED).deletedCount shouldBe 0
        originalsCount(id) shouldBe 1

        clock.advance(Duration.ofSeconds(1))
        purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED).deletedCount shouldBe 1
        originalsCount(id) shouldBe 0
    }

    @Test
    fun `REQ-RET-01 원본만 지우고 마스킹본과 추출한 경험은 남긴다`() {
        val user = mockMvc.signupSession("keep@example.com")
        val id = upload(user)
        val experiences = jdbc.queryForObject("SELECT COUNT(*) FROM resume_experiences WHERE resume_id = ?", Int::class.java, id)!!

        clock.advance(Duration.ofDays(31))
        purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED)
        val again = relogin("keep@example.com") // 시계를 옮겨 토큰이 만료되었다

        val row = jdbc.queryForMap("SELECT masked_text, purged_at FROM resumes WHERE id = ?", id)
        (row["masked_text"] as String).isNotBlank() shouldBe true
        (row["purged_at"] != null) shouldBe true
        jdbc.queryForObject("SELECT COUNT(*) FROM resume_experiences WHERE resume_id = ?", Int::class.java, id) shouldBe experiences
        mockMvc.get("/api/resumes/$id") { cookie(again.accessCookie) }.andReturn().response.status shouldBe 200
    }

    @Test
    fun `REQ-RET-01 PDF 원본 파일과 원문 텍스트를 함께 지운다`() {
        val user = mockMvc.signupSession("pdf@example.com")
        val id = upload(user, pdf = TestPdfs.text("Backend developer resume with payment system work"))
        (jdbc.queryForObject("SELECT octet_length(original_file) FROM resume_originals WHERE resume_id = ?", Int::class.java, id)!! > 0) shouldBe true

        clock.advance(Duration.ofDays(30))
        purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED)

        originalsCount(id) shouldBe 0
    }

    // ── REQ-RET-04 멱등과 실행 기록 ───────────────────────────────────

    @Test
    fun `REQ-RET-04 두 번 실행해도 결과가 같고 실행마다 대상 건수와 삭제 건수를 기록한다`() {
        val user = mockMvc.signupSession("twice@example.com")
        val old1 = upload(user)
        val old2 = upload(user)
        clock.advance(Duration.ofDays(10))
        val fresh = upload(relogin("twice@example.com"))
        clock.advance(Duration.ofDays(20)) // old는 30일, fresh는 20일

        val first = purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED)
        val second = purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED)

        first.targetCount shouldBe 2
        first.deletedCount shouldBe 2
        second.targetCount shouldBe 0
        second.deletedCount shouldBe 0
        listOf(old1, old2).forEach { originalsCount(it) shouldBe 0 }
        originalsCount(fresh) shouldBe 1
        runs().map { it["target_count"] to it["deleted_count"] } shouldBe listOf(2 to 2, 0 to 0)
    }

    @Test
    fun `REQ-RET-04 동시에 실행해도 원본마다 한 번만 지운다`() {
        repeat(5) { round ->
            val user = mockMvc.signupSession("race-$round@example.com")
            val ids = (1..3).map { upload(user) }
            clock.advance(Duration.ofDays(30))

            val barrier = CyclicBarrier(2)
            val pool = Executors.newFixedThreadPool(2)
            val results = try {
                (1..2).map {
                    pool.submit(Callable { barrier.await(10, TimeUnit.SECONDS); purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED) })
                }.map { it.get(30, TimeUnit.SECONDS) }
            } finally {
                pool.shutdownNow()
            }

            results.sumOf { it.deletedCount } shouldBe 3
            ids.forEach { originalsCount(it) shouldBe 0 }
        }
    }

    @Test
    fun `REQ-RET-04 운영자는 파기 작업을 직접 실행하고 기록을 볼 수 있고 일반 사용자는 403이다`() {
        mockMvc.signup(ADMIN_EMAIL)
        upload(mockMvc.signupSession("user@example.com"))
        clock.advance(Duration.ofDays(30))
        val admin = relogin(ADMIN_EMAIL)
        val user = relogin("user@example.com")

        mockMvc.post("/api/admin/purge-runs") { cookie(user.accessCookie) }.andReturn().response.status shouldBe 403
        val run = mockMvc.post("/api/admin/purge-runs") { cookie(admin.accessCookie) }.andReturn().response
        run.status shouldBe 200
        jsonMapper.readTree(run.contentAsString).let {
            it["targetCount"].intValue() shouldBe 1
            it["deletedCount"].intValue() shouldBe 1
            it["trigger"].stringValue() shouldBe "MANUAL"
        }
        val list = jsonMapper.readTree(mockMvc.get("/api/admin/purge-runs") { cookie(admin.accessCookie) }.andReturn().response.contentAsString)
        list.size() shouldBe 1
        runs().single()["trigger"] shouldBe "MANUAL"
    }

    // ── REQ-RET-05 파기 후 접근 불가 ──────────────────────────────────

    @Test
    fun `REQ-RET-05 파기 후에는 목록, 상세, 원본 저장소 어디에서도 원본을 읽을 수 없다`() {
        val user = mockMvc.signupSession("gone@example.com")
        val id = upload(user)
        clock.advance(Duration.ofDays(30))
        purge.purgeExpiredOriginals(PurgeTrigger.SCHEDULED)
        val again = relogin("gone@example.com")

        listOf("/api/resumes", "/api/resumes/$id").forEach { path ->
            val body = mockMvc.get(path) { cookie(again.accessCookie) }.andReturn().response.contentAsString
            body shouldNotContain phone
            body shouldNotContain "박민수"
        }
        jdbc.queryForList("SELECT resume_id FROM resume_originals", Long::class.java).shouldBeEmpty()
        // 원본 PDF 보기(REQ-RES-05)도 파기 뒤에는 410이고 원본을 돌려주지 않는다
        mockMvc.get("/api/resumes/$id/original") { cookie(again.accessCookie) }.andReturn().response.let {
            it.status shouldBe 410
            it.contentType shouldBe "application/problem+json"
            it.contentAsString shouldContain "RESUME_ORIGINAL_PURGED"
        }
        mockMvc.get("/api/resumes/$id") { cookie(again.accessCookie) }.andReturn().response.contentAsString shouldContain "\"originalAvailable\":false"
        // 원문 텍스트를 돌려주는 필드는 없다
        mockMvc.get("/api/openapi.json").andReturn().response.contentAsString.let {
            it shouldNotContain "originalText"
            it shouldNotContain "originalFile"
        }
    }

    // ── 상세 조회가 원본을 읽지 않음 (#57 후속) ───────────────────────

    @Test
    fun `REQ-RET-01 이력서 상세는 원본을 읽지 않는다 - 원본은 별도 표에 있고 이력서 엔티티에 매핑되지 않는다`() {
        jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name = 'resumes'", String::class.java,
        ).filterNotNull().filter { it.startsWith("original") }.shouldBeEmpty()
        jdbc.queryForList(
            "SELECT column_name FROM information_schema.columns WHERE table_name = 'resume_originals'", String::class.java,
        ).filterNotNull() shouldContainExactlyInAnyOrder listOf("resume_id", "original_file", "original_text", "uploaded_at")
        Resume::class.java.declaredFields.map { it.name }.filter { it.startsWith("original") }.shouldBeEmpty()
    }
}
