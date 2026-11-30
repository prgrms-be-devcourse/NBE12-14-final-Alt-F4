package com.team4.live_calendar.domain.room.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import java.time.OffsetDateTime

// 확정 일정 수정. 범위 규칙은 확정과 같다
// version은 필수: 받은 확정 일정의 version을 그대로 보낸다. 그사이 다른 참여자가 먼저 바꿨으면 409
class RoomEventUpdateRequest(
    @field:NotBlank
    @field:Size(max = 200)
    val title: String,

    val startAt: OffsetDateTime,

    val endAt: OffsetDateTime,

    @field:NotNull
    val version: Long? = null,
)
