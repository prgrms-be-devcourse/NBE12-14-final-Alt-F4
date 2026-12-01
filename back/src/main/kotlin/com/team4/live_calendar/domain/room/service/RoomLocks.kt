package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.SchedulingRoomRepository
import org.springframework.stereotype.Component

// 같은 방의 삭제·참여 수락을 차례로 처리하는 방 줄 잠금. 부르는 서비스의 트랜잭션 안에서 쓴다
// 잠금 순서: 방 줄 → (캘린더 줄) → 이용 관계·참여 행. 모든 경로가 이 순서를 지켜야 서로 기다리다 교착이 나지 않는다
@Component
class RoomLocks(
    private val schedulingRoomRepository: SchedulingRoomRepository,
) {

    fun lock(roomId: Long) {
        schedulingRoomRepository.findForUpdate(roomId)
    }

    // 잠근 뒤 삭제되지 않은 방만 돌려준다. 잠금 읽기라 먼저 커밋된 삭제를 본다
    // 이미 불러 둔 방이면 Hibernate가 옛 값을 돌려주므로, 이 방을 읽기 전에 부른다
    fun lockActive(roomId: Long): SchedulingRoom? =
        schedulingRoomRepository.findForUpdate(roomId)?.takeIf { it.deletedAt == null }

}
