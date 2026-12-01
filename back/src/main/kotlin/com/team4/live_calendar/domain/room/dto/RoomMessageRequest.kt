package com.team4.live_calendar.domain.room.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size

// 채팅 보내기. 빈칸만 있는 메시지는 거절한다
class RoomMessageRequest(
    @field:NotBlank
    @field:Size(max = 1000)
    val content: String,

    // 메시지마다 프론트가 만든 id (UUID). 전송에 실패해 다시 보낼 때 같은 값을 쓰면 한 번만 저장된다
    @field:NotBlank
    @field:Size(max = 100)
    val clientMessageId: String,
)
