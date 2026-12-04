package com.mockinterview.share.infra

import com.mockinterview.share.domain.ShareLink
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface ShareLinkRepository : JpaRepository<ShareLink, Long> {
    fun findByTokenHash(tokenHash: String): ShareLink?

    fun findByInterviewIdOrderByCreatedAtDescIdDesc(interviewId: Long): List<ShareLink>

    fun findByUserIdAndRevokedAtIsNull(userId: Long): List<ShareLink>

    /** 열람 기록 (REQ-SHR-04). 동시에 열어도 횟수가 빠지지 않도록 한 문장으로 올린다 */
    @Modifying
    @Query(
        value = "UPDATE share_links SET view_count = view_count + 1, last_viewed_at = :now WHERE id = :id",
        nativeQuery = true,
    )
    fun recordView(@Param("id") id: Long, @Param("now") now: Instant): Int
}
