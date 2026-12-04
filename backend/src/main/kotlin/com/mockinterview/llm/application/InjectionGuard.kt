package com.mockinterview.llm.application

import com.mockinterview.llm.domain.InjectionDetector
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant

/**
 * 탐지 기록 한 건 (`injection_events`). 원문은 담지 않는다.
 *
 * @property source 데이터 영역 이름. 채점의 `qa_N`은 `answer`로 모은다
 * @property patternId [com.mockinterview.llm.domain.InjectionPatternId]의 이름
 */
data class InjectionEvent(val userId: Long?, val source: String, val patternId: String, val createdAt: Instant)

fun interface InjectionEventRecorder {
    /** 기록 실패가 LLM 작업을 실패시키지 않도록 구현은 예외를 삼킨다. */
    fun record(events: List<InjectionEvent>)
}

/**
 * 화면에 보여 줄 인젝션 경고 (REQ-INJ-02). 원문은 담지 않는다.
 *
 * @property blockedCount 무력화한 문장 수. 0이면 경고를 띄우지 않는다
 * @property patternIds 문장마다 가장 먼저 걸린 규칙 이름
 */
data class InjectionWarning(val blockedCount: Int, val patternIds: List<String>) {
    val detected: Boolean get() = blockedCount > 0
}

/**
 * 프롬프트 인젝션 방어 입구 (REQ-INJ-02). 규칙은 [InjectionDetector]에 있다.
 *
 * - LLM 게이트웨이는 2단계 입력 필터에서 [neutralize]를 부른다. 다른 모듈이 LLM에 보낼 텍스트를 미리 바꿀 필요는 없다.
 * - 공고와 이력서를 받는 모듈은 저장 응답에 경고를 실으려고 [inspect]를 부른다. 이 호출은 기록을 남기지 않는다
 *   (기록은 실제로 LLM에 보낼 때 게이트웨이가 한 번 남긴다).
 */
@Service
class InjectionGuard(
    private val recorder: InjectionEventRecorder,
    private val clock: Clock,
) {

    /** 화면 경고용. 텍스트를 바꾸지도, 기록하지도 않는다. */
    fun inspect(text: String): InjectionWarning {
        val scan = InjectionDetector.neutralize(text)
        return InjectionWarning(scan.blocked.size, scan.blocked.map { it.patternId.name })
    }

    /** 공격 문장을 무력화한 텍스트를 돌려주고, 무력화한 문장마다 한 건씩 기록한다. */
    fun neutralize(source: String, text: String, context: LlmCallContext): String {
        val scan = InjectionDetector.neutralize(text)
        if (scan.detected) {
            val now = clock.instant()
            val normalizedSource = if (source.startsWith(SCORING_SEGMENT_PREFIX)) ANSWER_SOURCE else source
            recorder.record(scan.blocked.map { InjectionEvent(context.userId, normalizedSource, it.patternId.name, now) })
        }
        return scan.sanitized
    }

    private companion object {
        const val SCORING_SEGMENT_PREFIX = "qa_"
        const val ANSWER_SOURCE = "answer"
    }
}
