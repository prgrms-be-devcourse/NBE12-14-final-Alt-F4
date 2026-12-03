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

    fun lock(roomId: Long): SchedulingRoom? = schedulingRoomRepository.findForUpdate(roomId)

    // 잠근 뒤 삭제되지 않은 방만 돌려준다. 잠금 읽기라 먼저 커밋된 삭제를 본다
    // 삭제 여부는 SQL WHERE에서 검사하므로 미리 읽은 엔티티가 있어도 삭제된 방은 돌려주지 않는다
    fun lockActive(roomId: Long): SchedulingRoom? =
        schedulingRoomRepository.findActiveForUpdate(roomId)

}
