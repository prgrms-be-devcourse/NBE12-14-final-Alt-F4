package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.domain.room.entity.RoomMessage
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant

// 채팅 메시지 하나. 보낸 사람은 숫자 id 대신 회원 태그로 내보낸다 (나간 사람의 메시지도 그대로 남는다)
data class RoomMessageResponse(
    @PublicId(PublicIdKind.ROOM_MESSAGE) val id: Long,
    @PublicId(PublicIdKind.USER) val senderTag: Long,
    val nickname: String,
    val content: String,
    // 보낸 사람 화면이 "전송 중" 말풍선과 응답·신호로 온 메시지를 짝짓는 데 쓴다 (이전 메시지는 null)
    val clientMessageId: String?,
    val createdAt: Instant,
) {
    companion object {
        fun from(message: RoomMessage): RoomMessageResponse {
            val sender = message.member.user
            return RoomMessageResponse(
                id = requireNotNull(message.id),
                senderTag = requireNotNull(sender.id),
                nickname = sender.nickname,
                content = message.content,
                clientMessageId = message.clientMessageId,
                createdAt = message.createdAt,
            )
        }
    }
}
