package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

data class RoomDetailResponse(
    @PublicId(PublicIdKind.ROOM) val id: Long,
    val name: String,
    val startDate: LocalDate,
    // null이면 끝 없음
    val endDate: LocalDate?,
    val dailyStartTime: LocalTime,
    val dailyEndTime: LocalTime,
    val timezone: String,
    // 확정 일정이 들어가는 공통 캘린더. 프론트가 내 달력에서 이 방의 일정을 구분할 때 쓴다
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
    // 방장의 회원 태그
    @PublicId(PublicIdKind.USER) val ownerTag: Long,
    val isOwner: Boolean,
    val members: List<RoomMemberResponse>,
    val createdAt: Instant,
) {
    companion object {
        fun from(
            room: SchedulingRoom,
            members: List<RoomMember>,
            userId: Long,
        ): RoomDetailResponse =
            RoomDetailResponse(
                id = requireNotNull(room.id),
                name = room.name,
                startDate = room.startDate,
                endDate = room.endDate,
                dailyStartTime = room.dailyStartTime,
                dailyEndTime = room.dailyEndTime,
                timezone = room.timezone,
                calendarId = room.calendarId(),
                ownerTag = requireNotNull(room.owner.id),
                isOwner = room.isOwner(userId),
                members = members.map { RoomMemberResponse.from(it, room) },
                createdAt = room.createdAt,
            )
    }
}
