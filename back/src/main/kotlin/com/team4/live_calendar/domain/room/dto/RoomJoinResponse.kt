package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

// 참여 후 프론트가 이 방 상세로 이동한다 (링크 수락, 지정 초대 수락에서 같이 쓴다)
data class RoomJoinResponse(
    @PublicId(PublicIdKind.ROOM) val roomId: Long,
)