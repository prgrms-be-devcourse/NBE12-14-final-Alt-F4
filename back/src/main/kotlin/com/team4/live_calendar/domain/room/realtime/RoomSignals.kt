package com.team4.live_calendar.domain.room.realtime

import com.team4.live_calendar.domain.room.dto.RoomMessageResponse
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Component

// 방 신호 발행. 부르는 서비스의 트랜잭션 안에서 부르고, 실제 전송은 커밋 뒤(RoomSignalListener)
@Component
class RoomSignals(
    private val eventPublisher: ApplicationEventPublisher,
    private val publicIds: PublicIds,
) {

    fun publish(room: SchedulingRoom, type: RoomSignalType) {
        eventPublisher.publishEvent(RoomSignal(type, codeOf(room)))
    }

    fun chat(room: SchedulingRoom, message: RoomMessageResponse) {
        eventPublisher.publishEvent(RoomSignal(RoomSignalType.CHAT_MESSAGE, codeOf(room), message))
    }

    private fun codeOf(room: SchedulingRoom): String = publicIds.encode(PublicIdKind.ROOM, requireNotNull(room.id))
}
