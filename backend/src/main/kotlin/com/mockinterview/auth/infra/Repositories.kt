package com.mockinterview.auth.infra

import com.mockinterview.auth.domain.RefreshToken
import com.mockinterview.auth.domain.User
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface UserRepository : JpaRepository<User, Long> {
    fun findByEmail(email: String): User?

    /** 회원 탈퇴: 행을 지우고 나머지는 외래 키가 지우거나 익명화한다 (REQ-RET-02) */
    @Modifying
    @Query(value = "DELETE FROM users WHERE id = :id", nativeQuery = true)
    fun deleteHard(@Param("id") id: Long): Int

    fun existsByEmail(email: String): Boolean

    /** 데모 계정을 없을 때만 만든다. 동시에 실행돼도 email 유일 제약으로 하나만 남는다. */
    @Modifying
    @Query(
        value = """
            INSERT INTO users (email, password_hash, role, is_demo, created_at)
            VALUES (:email, :passwordHash, 'USER', TRUE, :now)
            ON CONFLICT (email) DO NOTHING
        """,
        nativeQuery = true,
    )
    fun insertDemoIfAbsent(
        @Param("email") email: String,
        @Param("passwordHash") passwordHash: String,
        @Param("now") now: Instant,
    ): Int
}

interface RefreshTokenRepository : JpaRepository<RefreshToken, Long> {
    /** 같은 토큰으로 동시에 갱신하면 두 번째 요청은 교체된 토큰을 보게 된다(재사용으로 처리). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT t FROM RefreshToken t WHERE t.tokenHash = :hash")
    fun findByHashForUpdate(@Param("hash") hash: String): RefreshToken?

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE RefreshToken t SET t.revokedAt = :now WHERE t.familyId = :familyId AND t.revokedAt IS NULL")
    fun revokeFamily(@Param("familyId") familyId: UUID, @Param("now") now: Instant): Int
}

/** 요청마다 부르는 가벼운 존재 확인 (기본 키 조회 한 번) */
@org.springframework.stereotype.Component
class JdbcActiveUserChecker(private val jdbc: org.springframework.jdbc.core.JdbcTemplate) : com.mockinterview.auth.application.ActiveUserChecker {
    override fun isActive(userId: Long): Boolean =
        jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM users WHERE id = ? AND deleted_at IS NULL)", Boolean::class.java, userId) == true
}
