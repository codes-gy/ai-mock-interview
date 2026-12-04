package com.mockinterview.resume.infra

import com.mockinterview.resume.application.PdfExtractionException
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import org.junit.jupiter.api.Test

class PdfTextExtractorTest {

    private val extractor = PdfBoxTextExtractor()

    @Test
    fun `REQ-RES-01 텍스트가 있는 PDF에서 여러 쪽의 텍스트를 추출한다`() {
        val pdf = TestPdfs.text("Backend developer resume", "Built a payment system with Kotlin", "Page two: on-call lead")

        val text = extractor.extract(pdf)

        text shouldContain "Backend developer resume"
        text shouldContain "Built a payment system with Kotlin"
        text shouldContain "Page two: on-call lead"
    }

    @Test
    fun `REQ-RES-01 텍스트를 추출할 수 없는 PDF(이미지 스캔본)는 안내와 함께 거부한다`() {
        val error = shouldThrow<PdfExtractionException> { extractor.extract(TestPdfs.imageOnly()) }

        error.reason shouldBe PdfExtractionException.Reason.NO_TEXT
        error.message!! shouldContain "텍스트를 추출할 수 없는 PDF"
    }

    @Test
    fun `REQ-RES-01 PDF가 아닌 파일이나 깨진 PDF는 거부한다`() {
        shouldThrow<PdfExtractionException> { extractor.extract("not a pdf".toByteArray()) }.reason shouldBe
            PdfExtractionException.Reason.NOT_PDF
        val broken = TestPdfs.text("hello").copyOf(200)
        shouldThrow<PdfExtractionException> { extractor.extract(broken) }.reason shouldBe PdfExtractionException.Reason.NOT_PDF
    }

    @Test
    fun `REQ-RES-01 암호가 걸린 PDF는 읽을 수 없다고 거부한다`() {
        shouldThrow<PdfExtractionException> { extractor.extract(TestPdfs.encrypted("secret text")) }.reason shouldBe
            PdfExtractionException.Reason.ENCRYPTED
    }
}
