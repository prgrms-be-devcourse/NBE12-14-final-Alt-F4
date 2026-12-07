package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant

// 방 상세의 참여자 한 명
data class RoomMemberResponse(
    // 회원 태그. 화면에는 "닉네임#태그"로 보인다
    @PublicId(PublicIdKind.USER) val tag: Long,
    val nickname: String,
    val isOwner: Boolean,
    val joinedAt: Instant,
) {
    companion object {
        fun from(member: RoomMember, room: SchedulingRoom): RoomMemberResponse {
            val userId = requireNotNull(member.user.id)
            return RoomMemberResponse(
                tag = userId,
                nickname = member.user.nickname,
                isOwner = room.isOwner(userId),
                joinedAt = member.joinedAt,
            )
        }
    }
}
