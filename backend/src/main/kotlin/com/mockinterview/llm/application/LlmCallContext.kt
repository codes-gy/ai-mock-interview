package com.mockinterview.llm.application

/**
 * 게이트웨이 호출마다 넘기는 호출자 정보.
 *
 * @property userId 요청한 회원. 시스템 작업이면 null. 마스킹(본인 이름, REQ-PII-06)과 인젝션 탐지 기록에 쓴다.
 * @property forceFake true면 `LLM_PROVIDER`와 관계없이 가짜 LLM을 쓴다. 데모 계정은 항상 true로 호출한다
 *   (기획서 9장: 데모 계정도 가짜 LLM, 비용 0원).
 */
data class LlmCallContext(
    val userId: Long?,
    val forceFake: Boolean = false,
) {
    companion object {
        /** 회원과 무관한 시스템 작업 */
        val SYSTEM = LlmCallContext(userId = null)
    }
}
