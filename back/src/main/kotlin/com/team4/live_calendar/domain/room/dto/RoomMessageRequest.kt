package com.team4.live_calendar.domain.room.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

// 채팅 보내기. 빈칸만 있는 메시지는 거절한다
class RoomMessageRequest(
    @field:NotBlank
    @field:Size(max = 1000)
    val content: String,
)
