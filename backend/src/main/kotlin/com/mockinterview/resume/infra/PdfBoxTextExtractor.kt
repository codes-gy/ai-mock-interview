package com.mockinterview.resume.infra

import com.mockinterview.resume.application.PdfExtractionException
import com.mockinterview.resume.application.PdfExtractionException.Reason
import com.mockinterview.resume.application.ResumeTextExtractor
import org.apache.pdfbox.Loader
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.text.PDFTextStripper
import org.springframework.stereotype.Component
import java.io.IOException

/**
 * Apache PDFBox 3으로 PDF 텍스트를 추출한다 (REQ-RES-01).
 * 순수 자바 구현이라 네이티브 의존성이 없어 Heroku 컨테이너와 CI에서 그대로 돈다.
 * 글자가 하나도 없으면(이미지 스캔본) 문자 인식(OCR)은 하지 않고 텍스트를 붙여 넣도록 안내한다.
 */
@Component
class PdfBoxTextExtractor : ResumeTextExtractor {

    override fun extract(pdf: ByteArray): String {
        if (!looksLikePdf(pdf)) throw PdfExtractionException(Reason.NOT_PDF, NOT_PDF_MESSAGE)
        val text = try {
            Loader.loadPDF(pdf).use { document -> PDFTextStripper().getText(document) }
        } catch (e: InvalidPasswordException) {
            throw PdfExtractionException(Reason.ENCRYPTED, ENCRYPTED_MESSAGE)
        } catch (e: IOException) {
            throw PdfExtractionException(Reason.NOT_PDF, NOT_PDF_MESSAGE)
        }
        if (text.isBlank()) throw PdfExtractionException(Reason.NO_TEXT, NO_TEXT_MESSAGE)
        return text
    }

    /** PDF 파일은 앞부분에 `%PDF-` 표지가 있다 (확장자나 Content-Type은 믿지 않는다) */
    private fun looksLikePdf(bytes: ByteArray): Boolean {
        val head = String(bytes, 0, minOf(bytes.size, 1024), Charsets.ISO_8859_1)
        return head.contains("%PDF-")
    }

    companion object {
        const val NOT_PDF_MESSAGE = "PDF 파일이 아니거나 손상된 파일입니다"
        const val ENCRYPTED_MESSAGE = "암호가 걸린 PDF는 읽을 수 없습니다. 암호를 풀어 다시 올려 주세요"
        const val NO_TEXT_MESSAGE = "텍스트를 추출할 수 없는 PDF입니다(이미지로 스캔한 파일 등). 문서 프로그램에서 PDF로 저장해 글자를 고를 수 있는 파일로 올려 주세요"
    }
}
