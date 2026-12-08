package com.mockinterview.jobposting.application

import java.net.URI

/** 공고 페이지를 읽지 못한 이유 (REQ-JD-01). 사용자에게 보여 줄 문장은 [message] */
enum class PostingFetchFailure(val message: String) {
    BLOCKED_HOST("내부 네트워크 주소는 읽을 수 없습니다"),
    UNREACHABLE("공고 페이지에 연결하지 못했습니다"),
    TIMEOUT("공고 페이지가 제때 응답하지 않았습니다"),
    HTTP_ERROR("공고 페이지가 오류로 응답했습니다"),
    NOT_HTML("웹 페이지(HTML)가 아니라서 읽을 수 없습니다"),
    TOO_LARGE("공고 페이지가 너무 커서 읽을 수 없습니다"),
    TOO_MANY_REDIRECTS("다른 주소로 넘겨주는 횟수가 너무 많습니다"),
    NO_TEXT("페이지에서 공고 본문을 찾지 못했습니다. 로그인해야 보이거나 화면을 스크립트로 그리는 사이트일 수 있습니다"),
}

class PostingFetchException(val failure: PostingFetchFailure, message: String = failure.message) : RuntimeException(message)

/**
 * 공고 페이지를 읽어 본문을 돌려주는 포트 (REQ-JD-01, ADR-017). 구현은 jobposting.infra의 HTTP 어댑터.
 * 읽지 못하면 [PostingFetchException]. 돌려주는 본문은 앞뒤 공백을 뺐고 최대 길이까지만 담는다(최소 길이 검사는 서비스가 한다)
 */
fun interface PostingPageReader {
    fun read(url: URI): String
}
