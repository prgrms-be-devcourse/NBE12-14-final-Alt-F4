package com.team4.live_calendar.domain.room.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.OffsetDateTime

// 확정. 시간대 포함 ISO-8601 (예: 2026-11-25T14:00:00+09:00)
// 조율 기간 안 어느 하루의 시간 범위 하나 안이어야 한다 (범위가 자정을 넘으면 일정도 자정을 넘을 수 있다)
class RoomEventRequest(
    @field:NotBlank
    @field:Size(max = 200)
    val title: String,

    val startAt: OffsetDateTime,

    val endAt: OffsetDateTime,
)
