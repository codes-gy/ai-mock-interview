package com.mockinterview.jobposting.application

import com.mockinterview.common.error.BusinessException
import com.mockinterview.common.error.ErrorCode
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.ArrayDeque

/**
 * 공고 페이지 읽기 요청 제한 (REQ-JD-01, ADR-017). 공고 주소 등록은 서버가 외부 페이지를 읽으므로,
 * 서버를 외부 요청 중계에 쓰거나 요청 스레드를 묶어 두지 못하게 사용자마다 1분에 [Limits.perMinute]번, 한 번에 [Limits.concurrent]건으로 제한한다.
 * 기록은 서버 메모리에 둔다(웹 서버 한 대 기준). 서버가 여러 대가 되면 공유 저장소로 옮긴다.
 * 거절된 요청은 횟수에 세지 않는다.
 */
@Component
class PostingFetchLimiter(private val limits: Limits, private val clock: Clock) {

    @ConfigurationProperties("app.job-posting.rate-limit")
    data class Limits(val perMinute: Int = 5, val concurrent: Int = 1)

    private class UserState {
        val started = ArrayDeque<Instant>()
        var running = 0
    }

    private val users = HashMap<Long, UserState>()

    /** 읽기를 시작한다. 다 읽으면(실패해도) 돌려받은 허가를 닫는다. 한도를 넘으면 429 RATE_LIMITED */
    fun acquire(userId: Long): AutoCloseable {
        val now = clock.instant()
        synchronized(users) {
            val state = users.getOrPut(userId) { UserState() }
            while (state.started.isNotEmpty() && !state.started.peekFirst().isAfter(now.minus(WINDOW))) state.started.pollFirst()
            if (state.running >= limits.concurrent) throw BusinessException(ErrorCode.RATE_LIMITED, BUSY_MESSAGE)
            if (state.started.size >= limits.perMinute) throw BusinessException(ErrorCode.RATE_LIMITED, rateMessage(limits.perMinute))
            state.started.addLast(now)
            state.running++
        }
        var closed = false
        return AutoCloseable {
            synchronized(users) {
                if (closed) return@AutoCloseable
                closed = true
                val state = users[userId] ?: return@AutoCloseable
                state.running--
                if (state.running == 0 && state.started.isEmpty()) users.remove(userId)
            }
        }
    }

    /** 테스트끼리 기록이 섞이지 않게 비운다 */
    fun clear() = synchronized(users) { users.clear() }

    companion object {
        private val WINDOW: Duration = Duration.ofMinutes(1)
        const val BUSY_MESSAGE = "이미 공고 페이지를 읽고 있습니다. 끝난 뒤 다시 시도해 주세요"
        fun rateMessage(perMinute: Int) = "공고 페이지는 1분에 ${perMinute}번까지 읽을 수 있습니다. 잠시 뒤 다시 시도해 주세요"
    }
}

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(PostingFetchLimiter.Limits::class)
class PostingFetchLimiterConfig
