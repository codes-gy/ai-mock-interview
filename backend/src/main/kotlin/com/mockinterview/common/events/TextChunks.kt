package com.mockinterview.common.events

/**
 * 완성된 텍스트를 화면에 점진적으로 보여 주기 위한 조각 나누기 (REQ-RT-01). 순수 함수.
 * 코드 포인트 단위로 나누어 보조 평면 문자(이모지 등)를 둘로 쪼개지 않는다. 조각을 순서대로 이으면 원문과 같다.
 */
object TextChunks {
    fun split(text: String, size: Int): List<String> {
        require(size >= 1) { "조각 크기는 1 이상이어야 합니다: $size" }
        if (text.isEmpty()) return listOf("")
        val codePoints = text.codePoints().toArray()
        return codePoints.toList().chunked(size).map { chunk -> String(chunk.toIntArray(), 0, chunk.size) }
    }
}
