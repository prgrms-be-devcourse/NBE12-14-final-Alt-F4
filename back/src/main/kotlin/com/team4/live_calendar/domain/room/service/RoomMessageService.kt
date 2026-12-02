package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.room.dto.RoomMessageRequest
import com.team4.live_calendar.domain.room.dto.RoomMessageResponse
import com.team4.live_calendar.domain.room.entity.RoomMessage
import com.team4.live_calendar.domain.room.realtime.RoomSignals
import com.team4.live_calendar.domain.room.repository.RoomMessageRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import org.springframework.dao.DataIntegrityViolationException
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
        val member = roomAccess.currentMemberForUpdate(roomId, userId)
        val clientMessageId = request.clientMessageId.trim()
        // 응답이 유실돼 같은 id로 다시 보낸 경우: 저장된 메시지를 돌려주고 신호는 다시 보내지 않는다 (다른 화면에 두 줄이 되지 않게)
        roomMessageRepository.findByMemberIdAndClientMessageId(requireNotNull(member.id), clientMessageId)
            ?.let { return RoomMessageResponse.from(it, publicIds) }
        // 같은 id가 동시에 들어오면 UNIQUE(V14)가 두 번째를 막는다. 잠시 뒤 다시 보내면 위에서 저장된 메시지를 받는다
        val saved = try {
            roomMessageRepository.saveAndFlush(RoomMessage.create(member, request.content, clientMessageId))
        } catch (e: DataIntegrityViolationException) {
            throw BusinessException(ErrorCode.IDEMPOTENCY_REQUEST_IN_PROGRESS)
        }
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
