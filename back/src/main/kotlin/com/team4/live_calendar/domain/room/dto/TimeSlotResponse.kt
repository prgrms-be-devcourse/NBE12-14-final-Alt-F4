package com.team4.live_calendar.domain.room.dto

import java.time.Instant

// 시간 구간 하나 (UTC 순간). 프론트가 보는 사람 시간대로 바꿔 그린다
data class TimeSlotResponse(
    val startAt: Instant,
    val endAt: Instant,
)
