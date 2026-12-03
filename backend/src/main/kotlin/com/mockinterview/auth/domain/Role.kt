package com.mockinterview.auth.domain

/** 사용자 역할 (REQ-AUTH-04). 운영자는 환경변수 ADMIN_EMAILS 목록으로 정한다. */
enum class Role {
    USER,
    ADMIN,
    ;

    companion object {
        fun forEmail(email: String, adminEmails: Collection<String>): Role {
            val normalized = EmailPolicy.normalize(email)
            return if (adminEmails.any { EmailPolicy.normalize(it) == normalized }) ADMIN else USER
        }
    }
}
