package com.mockinterview.notification.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.notification.application.NotificationList
import com.mockinterview.notification.application.NotificationService
import io.swagger.v3.oas.annotations.Operation
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/notifications")
class NotificationController(private val service: NotificationService) {

    @Operation(summary = "내 알림 최신 30개와 안 읽은 알림 수 (REQ-NTF-02). 새 알림은 SSE NOTIFICATION 이벤트로 알린다")
    @GetMapping
    fun list(@AuthenticationPrincipal user: CurrentUser): NotificationList = service.list(user)

    @Operation(summary = "알림 하나를 읽음으로 (남의 알림은 404)")
    @PostMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun markRead(@AuthenticationPrincipal user: CurrentUser, @PathVariable id: Long) = service.markRead(user, id)

    @Operation(summary = "내 알림을 모두 읽음으로")
    @PostMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun markAllRead(@AuthenticationPrincipal user: CurrentUser) = service.markAllRead(user)
}
