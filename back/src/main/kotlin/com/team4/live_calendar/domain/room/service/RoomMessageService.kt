package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.room.dto.RoomMessageRequest
import com.team4.live_calendar.domain.room.dto.RoomMessageResponse
import com.team4.live_calendar.domain.room.entity.RoomMessage
import com.team4.live_calendar.domain.room.realtime.RoomSignals
import com.team4.live_calendar.domain.room.repository.RoomMessageRepository
import com.team4.live_calendar.global.publicid.PublicIds
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

// 조율방 채팅. 보내기는 HTTP로 저장하고, 커밋 뒤 방 주소로 메시지를 뿌린다
@Service
@Transactional(readOnly = true)
class RoomMessageService(
    private val roomAccess: RoomAccess,
    private val roomMessageRepository: RoomMessageRepository,
    private val roomSignals: RoomSignals,
    private val publicIds: PublicIds,
) {

    @Transactional
    fun send(userId: Long, roomId: String, request: RoomMessageRequest): RoomMessageResponse {
        val member = roomAccess.currentMember(roomId, userId)
        val saved = roomMessageRepository.save(RoomMessage.create(member, request.content))
        val response = RoomMessageResponse.from(saved, publicIds)
        roomSignals.chat(member.room, response)
        return response
    }

    // 최신순 PAGE_SIZE개. 화면은 받은 목록을 뒤집어 아래가 최신이 되게 그린다
    fun findRecent(userId: Long, roomId: String, before: Long?): List<RoomMessageResponse> {
        val room = roomAccess.currentMember(roomId, userId).room
        return roomMessageRepository.findRecent(requireNotNull(room.id), before, PageRequest.of(0, PAGE_SIZE))
            .map { RoomMessageResponse.from(it, publicIds) }
    }

    companion object {
        private const val PAGE_SIZE = 50
    }
}
