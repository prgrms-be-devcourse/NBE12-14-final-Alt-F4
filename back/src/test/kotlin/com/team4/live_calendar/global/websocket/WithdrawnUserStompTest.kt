package com.team4.live_calendar.global.websocket

import com.team4.live_calendar.global.security.UserWithdrawnEvent
import com.team4.live_calendar.global.security.WithdrawnUserTokens
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.ApplicationEventPublisher
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// 탈퇴 이벤트는 커밋 뒤에만 처리된다: 남은 토큰 거절(재연결 포함) + 열린 연결에 로그아웃 신호
// 서버 스레드가 커밋된 데이터를 봐야 해서 테스트 트랜잭션 없이 진짜 서버로 확인한다
class WithdrawnUserStompTest : StompTestSupport() {

    @Autowired private lateinit var eventPublisher: ApplicationEventPublisher
    @Autowired private lateinit var transactionTemplate: TransactionTemplate
    @Autowired private lateinit var withdrawnUserTokens: WithdrawnUserTokens

    private fun publishWithdrawn(userId: Long, rollback: Boolean = false) {
        transactionTemplate.executeWithoutResult { status ->
            eventPublisher.publishEvent(UserWithdrawnEvent(userId, Instant.now()))
            if (rollback) status.setRollbackOnly()
        }
    }

    @Test
    fun `탈퇴가 커밋되면 열린 연결에 로그아웃 신호를 보낸다`() {
        // given
        val user = newUser()
        val received = connect(tokenOf(user)).subscribeTo(SyncSignalListener.USER_DISPLAY_QUEUE)

        // when
        // 구독 등록이 비동기라 받을 때까지 다시 보낸다 (같은 탈퇴를 다시 처리해도 결과는 같다)
        var signal: String? = null
        await().atMost(Duration.ofSeconds(5)).until {
            publishWithdrawn(requireNotNull(user.id))
            signal = received.poll(100, TimeUnit.MILLISECONDS)
            signal != null
        }

        // then
        assertTrue(requireNotNull(signal).contains("\"type\":\"ACCOUNT_CLOSED\""))
        assertTrue(withdrawnUserTokens.isWithdrawn(requireNotNull(user.id)))
    }

    @Test
    fun `탈퇴한 회원의 남은 토큰으로는 다시 연결할 수 없다`() {
        // given
        val user = newUser()
        val token = tokenOf(user)
        publishWithdrawn(requireNotNull(user.id))

        // when
        val reason = connectRejected(token)

        // then
        assertEquals("토큰이 올바르지 않습니다.", reason)
    }

    @Test
    fun `탈퇴가 롤백되면 토큰을 거절하지 않는다`() {
        // given
        val user = newUser()

        // when
        publishWithdrawn(requireNotNull(user.id), rollback = true)

        // then
        assertFalse(withdrawnUserTokens.isWithdrawn(requireNotNull(user.id)))
    }
}
