package com.mockinterview.interview.application

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.ZoneId

/** 면접 정책 값의 기본값이 기획서 7장과 같은지 본다 (application.yml이 없을 때의 기본값도 같은 기준) */
class InterviewPropertiesTest {

    @Test
    fun `REQ-ITV-03 REQ-ITV-04 REQ-ITV-02 REQ-ITV-06 REQ-LLM-06 기본 정책 값은 기획서 7장과 같고 규칙에 그대로 전달된다`() {
        val rules = InterviewProperties().toRules()

        rules.maxFollowUps shouldBe 2
        rules.answerTimeLimit shouldBe Duration.ofSeconds(180)
        rules.maxAnswerLength shouldBe 3_000
        rules.expireAfter shouldBe Duration.ofHours(24)
        rules.dailyStartLimit shouldBe 10
        rules.dayZone shouldBe ZoneId.of("Asia/Seoul")
    }
}
