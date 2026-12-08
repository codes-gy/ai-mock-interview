package com.mockinterview.jobposting.infra

import com.mockinterview.jobposting.application.PostingFetchException
import com.mockinterview.jobposting.application.PostingFetchFailure
import com.mockinterview.jobposting.application.PostingPageReader
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.ObjectMapper
import java.net.URI

/** 공고 페이지 읽기 어댑터: HTTP로 읽고([PostingPageFetcher]) 본문을 뽑는다([PostingTextExtractor]) */
class HttpPostingPageReader(
    private val fetcher: PostingPageFetcher,
    private val extractor: PostingTextExtractor,
) : PostingPageReader {
    override fun read(url: URI): String {
        val page = fetcher.fetch(url)
        return extractor.extract(page.body, page.contentType, page.finalUrl)
            ?: throw PostingFetchException(PostingFetchFailure.NO_TEXT)
    }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PostingPageFetcher.Settings::class)
class PostingPageReaderConfig {
    @Bean
    fun postingPageReader(settings: PostingPageFetcher.Settings, json: ObjectMapper): PostingPageReader =
        HttpPostingPageReader(PostingPageFetcher(settings), PostingTextExtractor(json))
}
