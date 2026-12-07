package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.LocalDate
import java.time.LocalTime

// 초대 확인 화면용. 참여 전이라 참여자 목록·공유 일정은 넣지 않는다
data class InvitePreviewResponse(
    @PublicId(PublicIdKind.ROOM) val roomId: Long,
    val name: String,
    val ownerNickname: String,
    val startDate: LocalDate,
    // null이면 끝 없음
    val endDate: LocalDate?,
    val dailyStartTime: LocalTime,
    val dailyEndTime: LocalTime,
    val timezone: String,
    // 이미 참여 중이면 프론트가 수락 버튼 대신 "방으로 이동"을 보여 준다
    val alreadyMember: Boolean,
) {
    companion object {
        fun from(room: SchedulingRoom, alreadyMember: Boolean): InvitePreviewResponse =
            InvitePreviewResponse(
                roomId = requireNotNull(room.id),
                name = room.name,
                ownerNickname = room.owner.nickname,
                startDate = room.startDate,
                endDate = room.endDate,
                dailyStartTime = room.dailyStartTime,
                dailyEndTime = room.dailyEndTime,
                timezone = room.timezone,
                alreadyMember = alreadyMember,
            )
    }
}
