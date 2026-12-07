package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.domain.room.entity.RoomInvitation
import com.team4.live_calendar.domain.room.entity.RoomInvitationStatus
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant

data class RoomInvitationResponse(
    @PublicId(PublicIdKind.ROOM_INVITATION) val id: Long,
    @PublicId(PublicIdKind.ROOM) val roomId: Long,
    val roomName: String,
    val inviterNickname: String,
    val status: RoomInvitationStatus,
    val createdAt: Instant,
) {
    companion object {
        fun from(invitation: RoomInvitation): RoomInvitationResponse =
            RoomInvitationResponse(
                id = requireNotNull(invitation.id),
                roomId = requireNotNull(invitation.room.id),
                roomName = invitation.room.name,
                inviterNickname = invitation.inviter.nickname,
                status = invitation.status,
                createdAt = invitation.createdAt,
            )
    }
}
