package com.mockinterview.resume.application

/** PDF에서 텍스트를 추출하지 못한 이유. 사용자에게 보여 줄 안내가 [message]다 */
class PdfExtractionException(val reason: Reason, message: String) : RuntimeException(message) {
    enum class Reason {
        /** PDF가 아니거나 깨졌다 */
        NOT_PDF,

        /** 암호가 걸려 열 수 없다 */
        ENCRYPTED,

        /** 글자가 없다 (이미지 스캔본) */
        NO_TEXT,
    }
}

/** PDF 텍스트 추출 포트 (REQ-RES-01). 구현은 resume.infra의 PDFBox 어댑터 */
fun interface ResumeTextExtractor {
    /** 추출한 텍스트. 추출할 수 없으면 [PdfExtractionException] */
    fun extract(pdf: ByteArray): String
}
