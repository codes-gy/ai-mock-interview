package com.mockinterview.resume.infra

import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream

/**
 * 테스트용 PDF를 메모리에서 만든다. 표준 글꼴은 한글을 담지 못하므로 [korean]은 테스트 리소스의 한글 글꼴을 넣는다.
 * 개인정보는 형식만 맞춘 가짜 값만 쓴다.
 */
object TestPdfs {

    /** 줄마다 한 쪽씩 텍스트를 쓴 PDF */
    fun text(vararg pages: String): ByteArray = build { doc ->
        val font = PDType1Font(Standard14Fonts.FontName.HELVETICA)
        pages.forEach { line ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(font, 12f)
                cs.newLineAtOffset(50f, 700f)
                // 긴 텍스트는 여러 줄로 나눈다 (한 줄 100자)
                line.chunked(100).forEachIndexed { i, chunk ->
                    if (i > 0) cs.newLineAtOffset(0f, -14f)
                    cs.showText(chunk)
                }
                cs.endText()
            }
        }
    }

    /**
     * 한글 텍스트 PDF. 이력서는 PDF로만 올리므로(ADR-016) 한글 이력서 문장은 이 PDF에 담아 올린다.
     * 줄바꿈마다 한 줄씩 쓰고, 한 쪽에 40줄이 넘으면 다음 쪽으로 넘긴다.
     */
    fun korean(text: String): ByteArray = build { doc ->
        val font = TestPdfs::class.java.getResourceAsStream("/fonts/KoreanTest.ttf").use { PDType0Font.load(doc, it) }
        text.lines().chunked(40).forEach { lines ->
            val page = PDPage()
            doc.addPage(page)
            PDPageContentStream(doc, page).use { cs ->
                cs.beginText()
                cs.setFont(font, 11f)
                cs.newLineAtOffset(40f, 740f)
                lines.forEachIndexed { i, line ->
                    if (i > 0) cs.newLineAtOffset(0f, -16f)
                    cs.showText(line)
                }
                cs.endText()
            }
        }
    }

    /** [length]자 영문 텍스트를 여러 쪽에 나눠 쓴 PDF (추출 텍스트 길이 경계용) */
    fun textOfLength(length: Int): ByteArray {
        val body = "a".repeat(length)
        return text(*body.chunked(4_000).toTypedArray())
    }

    /** 글자 없이 그림만 있는 PDF (이미지 스캔본) */
    fun imageOnly(): ByteArray = build { doc ->
        val page = PDPage()
        doc.addPage(page)
        val image = BufferedImage(200, 100, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply { fillRect(10, 10, 100, 50) }.dispose()
        }
        PDPageContentStream(doc, page).use { cs -> cs.drawImage(LosslessFactory.createFromImage(doc, image), 50f, 500f) }
    }

    /** 열람 암호가 걸린 PDF */
    fun encrypted(text: String): ByteArray = build { doc ->
        val page = PDPage()
        doc.addPage(page)
        PDPageContentStream(doc, page).use { cs ->
            cs.beginText()
            cs.setFont(PDType1Font(Standard14Fonts.FontName.HELVETICA), 12f)
            cs.newLineAtOffset(50f, 700f)
            cs.showText(text)
            cs.endText()
        }
        doc.protect(StandardProtectionPolicy("owner-pass", "user-pass", AccessPermission()).apply { encryptionKeyLength = 128 })
    }

    /** 텍스트 PDF 뒤에 주석 바이트를 붙여 정확히 [size]바이트로 만든다 (크기 경계용, PDF 뒤의 잉여 바이트는 무시된다) */
    fun ofSize(size: Int): ByteArray {
        val base = text("Resume padded to a fixed size")
        require(size >= base.size) { "기본 PDF(${base.size}바이트)보다 작게 만들 수 없습니다" }
        return base + ByteArray(size - base.size) { ' '.code.toByte() }
    }

    private fun build(fill: (PDDocument) -> Unit): ByteArray = PDDocument().use { doc ->
        fill(doc)
        ByteArrayOutputStream().also { doc.save(it) }.toByteArray()
    }
}
