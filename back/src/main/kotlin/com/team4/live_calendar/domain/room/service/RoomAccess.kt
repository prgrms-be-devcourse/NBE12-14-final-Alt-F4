package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.room.entity.RoomMember
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import org.springframework.stereotype.Component

// 조율방 접근 판단을 한 곳에 모은다. "현재 참여자"는 left_at이 비어 있는 참여 행이다 (ERD 10절)
// roomId는 컨트롤러가 방 코드에서 바꾼 숫자 PK다. 못 읽은 코드는 PublicIds.UNKNOWN이라 없는 방과 같은 404가 된다
@Component
class RoomAccess(
    private val roomMemberRepository: RoomMemberRepository,
    private val roomLocks: RoomLocks,
) {

    // 못 읽는 코드, 없는 방, 참여자가 아닌 방 모두 같은 404 (방이 있는지 알려주지 않는다)
    fun currentMember(roomId: Long, userId: Long): RoomMember =
        roomMemberRepository.findCurrentMember(roomId, userId)
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)

    // 쓰기 작업은 방 삭제·참여·나가기와 같은 방 줄을 먼저 잠근다.
    fun currentMemberForUpdate(roomId: Long, userId: Long): RoomMember =
        memberForUpdate(roomId, userId).takeIf { it.isActive() }
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)

    // 나가기 재시도는 과거 참여 행도 확인한다. 한 번도 참여하지 않은 사람은 계속 404다.
    fun memberForUpdate(roomId: Long, userId: Long): RoomMember {
        roomLocks.lockActive(roomId) ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        return roomMemberRepository.findByRoomIdAndUserId(roomId, userId)
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
    }

    // 삭제를 완료한 방장 본인의 재요청만 성공으로 처리할 수 있도록 보관된 방도 잠근다.
    fun ownedRoomForDeletion(roomId: Long, userId: Long): SchedulingRoom {
        val room = roomLocks.lock(roomId) ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        if (room.deletedAt != null) {
            if (!room.isOwner(userId)) throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
            return room
        }
        val member = roomMemberRepository.findCurrentMember(roomId, userId)
            ?: throw BusinessException(ErrorCode.ROOM_NOT_FOUND)
        if (!room.isOwner(userId)) throw BusinessException(ErrorCode.NOT_ROOM_OWNER)
        return member.room
    }

    // 비참여자는 404, 참여자지만 방장이 아니면 403 (참여자는 방이 있는 걸 이미 안다)
    fun ownedRoom(roomId: Long, userId: Long): SchedulingRoom {
        val room = currentMember(roomId, userId).room
        if (!room.isOwner(userId)) throw BusinessException(ErrorCode.NOT_ROOM_OWNER)
        return room
    }
}