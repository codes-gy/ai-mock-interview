package com.mockinterview.notification.infra

import com.mockinterview.notification.domain.Notification
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant

interface NotificationRepository : JpaRepository<Notification, Long> {

    /** 최신순(같은 시각이면 나중에 생긴 것이 먼저) */
    @Query("SELECT n FROM Notification n WHERE n.userId = :userId ORDER BY n.createdAt DESC, n.id DESC")
    fun findLatest(@Param("userId") userId: Long, page: Pageable): List<Notification>

    fun countByUserIdAndReadAtIsNull(userId: Long): Long

    @Modifying
    @Query("UPDATE Notification n SET n.readAt = :now WHERE n.userId = :userId AND n.readAt IS NULL")
    fun markAllRead(@Param("userId") userId: Long, @Param("now") now: Instant): Int

    @Modifying
    @Query("DELETE FROM Notification n WHERE n.userId = :userId")
    fun deleteAllByUser(@Param("userId") userId: Long): Int
}
