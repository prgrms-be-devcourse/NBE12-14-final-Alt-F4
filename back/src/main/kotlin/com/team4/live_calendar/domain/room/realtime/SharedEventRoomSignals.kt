package com.team4.live_calendar.domain.room.realtime

import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.repository.RoomSharedEventRepository
import org.springframework.stereotype.Component

// 원본 일정·캘린더·이용 관계가 바뀌어 공유 일정 화면이 달라지는 방에 SHARED_EVENTS_CHANGED를 보낸다
// 부르는 서비스의 트랜잭션 안에서 부르고, 실제 전송은 커밋 뒤(RoomSignalListener). 롤백되면 보내지 않는다
// 방 찾기는 일반 조회라, 잠금 조회가 있는 경로에서는 잠금 뒤에 부른다
@Component
class SharedEventRoomSignals(
    private val roomSharedEventRepository: RoomSharedEventRepository,
    private val roomSignals: RoomSignals,
) {

    // 일정 수정·삭제·복원
    fun eventChanged(eventId: Long) =
        publish(roomSharedEventRepository.findRoomsSharingEvent(eventId))

    // 캘린더 삭제·이름 변경, 방 삭제(공통 캘린더의 모든 이용 관계가 빠짐)
    fun calendarChanged(calendarId: Long) =
        publish(roomSharedEventRepository.findRoomsSharingCalendar(calendarId))

    // 한 사람의 그 캘린더 이용 관계가 생기거나 없어짐 (그 사람의 공유가 다시 보이거나 가려진다)
    fun userCalendarChanged(userId: Long, calendarId: Long) =
        publish(roomSharedEventRepository.findRoomsSharingUserCalendar(userId, calendarId))

    private fun publish(rooms: List<SchedulingRoom>) {
        rooms.forEach { roomSignals.publish(it, RoomSignalType.SHARED_EVENTS_CHANGED) }
    }
}
