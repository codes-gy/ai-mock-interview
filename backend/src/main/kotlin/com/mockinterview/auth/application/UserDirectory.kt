package com.mockinterview.auth.application

import com.mockinterview.auth.domain.EmailPolicy
import com.mockinterview.auth.infra.UserRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 이메일로 찾은 사용자. 운영자 화면에는 번호와 데모 여부만 내보낸다 */
data class UserRef(val id: Long, val isDemo: Boolean)

/** 운영자가 이메일로 사용자를 찾는다 (Issue #83). 대소문자와 앞뒤 공백은 가입 규칙대로 정규화한다. 탈퇴한 사용자는 없다 */
@Service
class UserDirectory(private val users: UserRepository) {
    @Transactional(readOnly = true)
    fun findByEmail(email: String): UserRef? =
        users.findByEmail(EmailPolicy.normalize(email))?.takeIf { it.isActive }?.let { UserRef(it.id, it.isDemo) }
}
