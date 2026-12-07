package com.team4.live_calendar.domain.room.realtime

import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.StompSubscriptionRule
import org.springframework.messaging.MessageHeaders
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

// 방 주소(/topic/rooms/{방 코드})는 그 방의 현재 참여자만 구독할 수 있다
// 거절하면 인터셉터가 그 구독만 조용히 버린다 (삭제된 방·나간 방·없는 코드 모두 같다)
@Component
class RoomTopicSubscriptionRule(
    private val roomMemberRepository: RoomMemberRepository,
    private val publicIds: PublicIds,
) : StompSubscriptionRule {

    override fun supports(destination: String): Boolean = ROOM_TOPIC.matches(destination)

    override fun canSubscribe(userId: Long, destination: String): Boolean {
        val roomId = roomIdOf(destination) ?: return false
        return roomMemberRepository.findCurrentMember(roomId, userId) != null
    }

    @Transactional(readOnly = true)
    override fun canReceive(userId: Long, destination: String, headers: MessageHeaders): Boolean {
        if (headers[RoomSignalListener.SIGNAL_TYPE_HEADER] != RoomSignalType.ROOM_DELETED.name) {
            return canSubscribe(userId, destination)
        }
        // 삭제 직전까지 참여 중이던 회원에게는 화면을 닫을 마지막 신호를 보낸다.
        val roomId = roomIdOf(destination) ?: return false
        val member = roomMemberRepository.findByRoomIdAndUserId(roomId, userId) ?: return false
        return member.isActive() && member.room.deletedAt != null
    }

    private fun roomIdOf(destination: String): Long? =
        ROOM_TOPIC.matchEntire(destination)?.groupValues?.get(1)?.let { publicIds.decode(PublicIdKind.ROOM, it) }

    companion object {
        // 와일드카드(*, **)가 섞인 주소를 막으려고 영문·숫자 코드 하나만 정확히 허용한다
        private val ROOM_TOPIC = Regex("${Regex.escape(RoomSignalListener.ROOM_TOPIC_PREFIX)}([0-9A-Za-z]+)")
    }
}
