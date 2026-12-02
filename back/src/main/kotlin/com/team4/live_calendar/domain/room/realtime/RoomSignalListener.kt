package com.team4.live_calendar.domain.room.realtime

import org.slf4j.LoggerFactory
import org.springframework.messaging.MessagingException
import org.springframework.messaging.simp.SimpMessageHeaderAccessor
import org.springframework.messaging.simp.SimpMessagingTemplate
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

// 방 신호를 커밋 뒤에 방 주소로 보낸다. 롤백되면 보내지 않는다 (캘린더 신호 SyncSignalListener와 같은 방식)
// @Transactional을 달지 않는다 (커밋 뒤 리스너에 기본 전파의 @Transactional이 있으면 앱 시작이 실패한다)
@Component
class RoomSignalListener(
    private val messagingTemplate: SimpMessagingTemplate,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun onRoomSignal(signal: RoomSignal) {
        try {
            // 도메인 판별용 내부 헤더를 STOMP native 헤더로 변환하지 않고 전달한다.
            val headers = SimpMessageHeaderAccessor.create().apply {
                setHeader(SIGNAL_TYPE_HEADER, signal.type.name)
                setLeaveMutable(true)
            }
            messagingTemplate.convertAndSend("$ROOM_TOPIC_PREFIX${signal.roomId}", signal, headers.messageHeaders)
        } catch (e: MessagingException) {
            // 신호를 못 보내도 저장은 끝났다. 받는 쪽은 다음 조회 때 최신을 본다
            log.warn("방 신호 전송 실패: roomId={}, type={}", signal.roomId, signal.type, e)
        }
    }

    companion object {
        const val SIGNAL_TYPE_HEADER = "roomSignalType"
        const val ROOM_TOPIC_PREFIX = "/topic/rooms/"
    }
}
