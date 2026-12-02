package com.team4.live_calendar.global.websocket

import org.springframework.context.event.EventListener
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.MessageHandler
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessageType
import org.springframework.messaging.support.ExecutorChannelInterceptor
import org.springframework.stereotype.Component
import org.springframework.web.socket.messaging.SessionConnectedEvent
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.util.concurrent.ConcurrentHashMap

// 브로커가 전송 작업을 실행하는 시점에 권한을 확인한다. 구독 뒤 나간 방의 내용도 여기서 차단한다.
@Component
class StompOutboundAccessInterceptor(
    private val subscriptionRules: List<StompSubscriptionRule>,
) : ExecutorChannelInterceptor {
    // 브로커의 전송 메시지에는 Principal이 없어서 인증된 연결 이벤트에서 회원을 기록한다.
    private val sessionUsers = ConcurrentHashMap<String, Long>()

    @EventListener
    fun connected(event: SessionConnectedEvent) {
        val sessionId = SimpMessageHeaderAccessor.getSessionId(event.message.headers) ?: return
        val userId = event.user?.name?.toLongOrNull() ?: return
        sessionUsers[sessionId] = userId
    }

    @EventListener
    fun disconnected(event: SessionDisconnectEvent) {
        sessionUsers.remove(event.sessionId)
    }

    override fun beforeHandle(message: Message<*>, channel: MessageChannel, handler: MessageHandler): Message<*>? {
        if (SimpMessageHeaderAccessor.getMessageType(message.headers) != SimpMessageType.MESSAGE) return message
        val destination = SimpMessageHeaderAccessor.getDestination(message.headers) ?: return message
        val rules = subscriptionRules.filter { it.supports(destination) }
        if (rules.isEmpty()) return message
        val sessionId = SimpMessageHeaderAccessor.getSessionId(message.headers) ?: return null
        val userId = sessionUsers[sessionId] ?: return null
        return message.takeIf { rules.any { it.canReceive(userId, destination, message.headers) } }
    }
}
