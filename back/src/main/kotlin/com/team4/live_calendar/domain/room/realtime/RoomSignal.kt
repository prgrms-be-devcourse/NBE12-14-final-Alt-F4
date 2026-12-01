package com.team4.live_calendar.domain.room.realtime

import com.team4.live_calendar.domain.room.dto.RoomMessageResponse
import java.time.Instant

// 방이 바뀌었다는 이벤트이자, 커밋 뒤 방 주소로 그대로 보내는 신호
// 엔티티가 아니라 값만 담는다 (커밋 뒤 리스너에서 지연 로딩을 하지 않으려고)
data class RoomSignal(
    val type: RoomSignalType,
    // 방 코드(Sqids)
    val roomId: String,
    // CHAT_MESSAGE일 때만
    val message: RoomMessageResponse? = null,
    val occurredAt: Instant = Instant.now(),
)
