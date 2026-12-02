package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import org.springframework.stereotype.Component

// 조율방 접근 판단을 한 곳에 모은다. "현재 참여자"는 left_at이 비어 있는 참여 행이다 (ERD 10절)
// roomId는 밖에서 받은 방 코드(Sqids)다. 숫자 PK는 받지 않는다
@Component
class RoomAccess(
    private val roomMemberRepository: RoomMemberRepository,
    private val publicIds: PublicIds,
    private val roomLocks: RoomLocks,
) {

    // 못 읽는 코드, 없는 방, 참여자가 아닌 방 모두 같은 404 (방이 있는지 알려주지 않는다)
    fun currentMember(roomId: String, userId: Long): RoomMember {
        val id = publicIds.room.decode(roomId) ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        return roomMemberRepository.findCurrentMember(id, userId)
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
    }

    // 쓰기 작업은 방 삭제·참여·나가기와 같은 방 줄을 먼저 잠근다.
    fun currentMemberForUpdate(roomId: String, userId: Long): RoomMember =
        memberForUpdate(roomId, userId).takeIf { it.isActive() }
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)

    // 나가기 재시도는 과거 참여 행도 확인한다. 한 번도 참여하지 않은 사람은 계속 404다.
    fun memberForUpdate(roomId: String, userId: Long): RoomMember {
        val id = publicIds.room.decode(roomId) ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        roomLocks.lockActive(id) ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        return roomMemberRepository.findByRoomIdAndUserId(id, userId)
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
    }

    // 삭제를 완료한 방장 본인의 재요청만 성공으로 처리할 수 있도록 보관된 방도 잠근다.
    fun ownedRoomForDeletion(roomId: String, userId: Long): SchedulingRoom {
        val id = publicIds.room.decode(roomId) ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        val room = roomLocks.lock(id) ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        if (room.deletedAt != null) {
            if (!room.isOwner(userId)) throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
            return room
        }
        val member = roomMemberRepository.findCurrentMember(id, userId)
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        if (!room.isOwner(userId)) throw BusinessException(ErrorCode.NOT_ROOM_OWNER)
        return member.room
    }

    // 비참여자는 404, 참여자지만 방장이 아니면 403 (참여자는 방이 있는 걸 이미 안다)
    fun ownedRoom(roomId: String, userId: Long): SchedulingRoom {
        val room = currentMember(roomId, userId).room
        if (!room.isOwner(userId)) throw BusinessException(ErrorCode.NOT_ROOM_OWNER)
        return room
    }
}