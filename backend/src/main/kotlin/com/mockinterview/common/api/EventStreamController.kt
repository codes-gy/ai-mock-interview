package com.mockinterview.common.api

import com.mockinterview.auth.application.CurrentUser
import com.mockinterview.common.events.UserEventHub
import io.swagger.v3.oas.annotations.Operation
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.MediaType
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

/**
 * 로그인 사용자의 이벤트 스트림 (ADR-012). 브라우저는 같은 출처의 `/api/events`에 `EventSource`로 연결한다(쿠키 인증).
 * 이벤트 형식은 [com.mockinterview.common.events.UserEvent].
 */
@RestController
@RequestMapping("/api/events")
class EventStreamController(private val hub: UserEventHub) {

    @Operation(summary = "내 작업 상태 변화 스트림 (SSE). 15초마다 heartbeat 주석을 보낸다")
    @GetMapping(produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun stream(@AuthenticationPrincipal user: CurrentUser, response: HttpServletResponse): SseEmitter {
        // 프록시(Next.js rewrites, Vercel, nginx)가 압축하거나 버퍼링하지 않도록 한다
        response.setHeader("Cache-Control", "no-cache, no-transform")
        response.setHeader("X-Accel-Buffering", "no")
        return hub.subscribe(user.id)
    }
}
