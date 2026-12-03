package com.mockinterview.auth.domain

import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

@Entity
@Table(name = "users")
class User(
    /** 정규화된(소문자) 이메일 */
    @Column(nullable = false, unique = true, length = EmailPolicy.MAX_LENGTH)
    val email: String,

    @Column(name = "password_hash", nullable = false, length = 100)
    var passwordHash: String,

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    var role: Role,

    /** 공용 데모 계정 여부. 데모 사용자의 LLM 호출은 항상 가짜 구현을 쓴다 (REQ-AUTH-05). */
    @Column(name = "is_demo", nullable = false)
    val isDemo: Boolean,

    @Column(name = "created_at", nullable = false)
    val createdAt: Instant,
) {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    val id: Long = 0

    @Column(name = "deleted_at")
    var deletedAt: Instant? = null

    val isActive: Boolean get() = deletedAt == null
}
