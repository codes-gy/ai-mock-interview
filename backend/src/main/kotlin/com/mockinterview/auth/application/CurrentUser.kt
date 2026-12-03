package com.mockinterview.auth.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Component

/**
 * 로그인한 사용자. 액세스 토큰에서 만들어지며 DB를 다시 조회하지 않는다.
 *
 * 다른 모듈에서 쓰는 법:
 * - 컨트롤러: `@AuthenticationPrincipal user: CurrentUser`
 * - 서비스: [CurrentUserProvider.current]
 * - LLM 호출: `LlmCallContext(userId = user.id, forceFake = user.isDemo)` — 데모 사용자는 항상 가짜 LLM (REQ-AUTH-05)
 */
data class CurrentUser(
    val id: Long,
    val email: String,
    val isAdmin: Boolean,
    /** 공용 데모 계정이면 true. 이 사용자의 LLM 호출은 실제 API를 쓰지 않는다. */
    val isDemo: Boolean,
)

/** 요청을 처리 중인 스레드의 로그인 사용자를 돌려준다. */
@Component
class CurrentUserProvider {
    fun currentOrNull(): CurrentUser? = SecurityContextHolder.getContext().authentication?.principal as? CurrentUser

    fun current(): CurrentUser = currentOrNull() ?: throw BusinessException(ErrorCode.UNAUTHENTICATED)
}

/**
 * 소유권 검사 (REQ-AUTH-03). 리소스가 없거나 다른 사용자의 것이면 똑같이 404 NOT_FOUND를 던져
 * 타인 리소스의 존재 여부를 숨긴다. 운영자도 예외가 아니다(운영자 기능은 `/api/admin` 아래 경로에서 따로 제공).
 *
 * ```
 * val interview = repository.findByIdOrNull(id).ownedBy(user) { it.userId }
 * ```
 */
inline fun <T : Any> T?.ownedBy(user: CurrentUser, ownerIdOf: (T) -> Long): T {
    if (this == null || ownerIdOf(this) != user.id) throw BusinessException(ErrorCode.NOT_FOUND)
    return this
}
