package com.mockinterview.interview.application

import com.mockinterview.interview.domain.InterviewRules
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import java.time.Duration
import java.time.ZoneId

/** 면접 정책 값 (기획서 7장). application.yml의 `app.interview` 한 곳에서 관리한다. */
@ConfigurationProperties("app.interview")
data class InterviewProperties(
    /** 꼬리 질문: 질문당 최대 횟수 */
    val maxFollowUps: Int = 2,
    /** 답변 제한 시간 */
    val answerTimeLimit: Duration = Duration.ofSeconds(180),
    /** 답변 최대 길이 (글자) */
    val maxAnswerLength: Int = 3_000,
    /** 마지막 활동 후 만료 */
    val expireAfter: Duration = Duration.ofHours(24),
    /** 사용자당 하루 면접 시작 상한 (REQ-LLM-06) */
    val dailyStartLimit: Int = 10,
    /** 하루 시작 상한의 날짜 기준 시간대. 한국 사용자 대상이라 한국 시간 자정에 초기화한다 */
    val dailyLimitZone: ZoneId = ZoneId.of("Asia/Seoul"),
) {
    fun toRules() = InterviewRules(maxFollowUps, answerTimeLimit, maxAnswerLength, expireAfter, dailyStartLimit, dailyLimitZone)
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(InterviewProperties::class)
class InterviewConfig {
    @Bean
    fun interviewRules(properties: InterviewProperties): InterviewRules = properties.toRules()
}
