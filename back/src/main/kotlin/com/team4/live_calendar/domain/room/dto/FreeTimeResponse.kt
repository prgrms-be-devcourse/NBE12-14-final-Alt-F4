package com.team4.live_calendar.domain.room.dto

// windows: 조회 구간 안의 겹치거나 맞닿은 부분을 합친 조율 범위 (화면에서 "고를 수 있는 칸")
// freeTimes: 그 범위에서 공유 일정·이 방의 확정 일정과 겹치지 않는 구간
data class FreeTimeResponse(
    val windows: List<TimeSlotResponse>,
    val freeTimes: List<TimeSlotResponse>,
)
