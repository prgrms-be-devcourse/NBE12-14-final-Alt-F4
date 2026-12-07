package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.LocalDate
import java.time.LocalTime

// 목록 화면용. 참여자 목록은 상세에서 본다
data class RoomSummaryResponse(
    @PublicId(PublicIdKind.ROOM) val id: Long,
    val name: String,
    val startDate: LocalDate,
    // null이면 끝 없음
    val endDate: LocalDate?,
    val dailyStartTime: LocalTime,
    val dailyEndTime: LocalTime,
    val timezone: String,
    // 확정 일정이 들어가는 공통 캘린더. 프론트가 사이드바에서 조율방 캘린더를 구분하고 방으로 이동할 때 쓴다
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
    val isOwner: Boolean,
) {
    companion object {
        fun from(room: SchedulingRoom, userId: Long): RoomSummaryResponse =
            RoomSummaryResponse(
                id = requireNotNull(room.id),
                name = room.name,
                startDate = room.startDate,
                endDate = room.endDate,
                dailyStartTime = room.dailyStartTime,
                dailyEndTime = room.dailyEndTime,
                timezone = room.timezone,
                calendarId = room.calendarId(),
                isOwner = room.isOwner(userId),
            )
    }
}
