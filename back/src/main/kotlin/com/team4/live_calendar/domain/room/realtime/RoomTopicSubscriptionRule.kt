package com.team4.live_calendar.domain.room.realtime

import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.StompSubscriptionRule
import org.springframework.stereotype.Component

// 방 주소(/topic/rooms/{방 코드})는 그 방의 현재 참여자만 구독할 수 있다
// 거절하면 인터셉터가 그 구독만 조용히 버린다 (삭제된 방·나간 방·없는 코드 모두 같다)
@Component
class RoomTopicSubscriptionRule(
    private val roomMemberRepository: RoomMemberRepository,
    private val publicIds: PublicIds,
) : StompSubscriptionRule {

    override fun supports(destination: String): Boolean = ROOM_TOPIC.matches(destination)

    override fun canSubscribe(userId: Long, destination: String): Boolean {
        val code = ROOM_TOPIC.matchEntire(destination)?.groupValues?.get(1) ?: return false
        val roomId = publicIds.room.decode(code) ?: return false
        return roomMemberRepository.findCurrentMember(roomId, userId) != null
    }

    companion object {
        // 와일드카드(*, **)가 섞인 주소를 막으려고 영문·숫자 코드 하나만 정확히 허용한다
        private val ROOM_TOPIC = Regex("${Regex.escape(RoomSignalListener.ROOM_TOPIC_PREFIX)}([0-9A-Za-z]+)")
    }
}
