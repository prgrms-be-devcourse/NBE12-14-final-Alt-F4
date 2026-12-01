package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.calendar.entity.Calendar
import com.team4.live_calendar.domain.calendar.repository.CalendarRepository
import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomSummaryResponse
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.realtime.RoomSignalType
import com.team4.live_calendar.domain.room.realtime.RoomSignals
import com.team4.live_calendar.domain.room.repository.RoomMemberRepository
import com.team4.live_calendar.domain.room.repository.SchedulingRoomRepository
import com.team4.live_calendar.domain.user.repository.UserRepository
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.publicid.PublicIds
import com.team4.live_calendar.global.websocket.CalendarChangedEvent
import com.team4.live_calendar.global.websocket.DisplayChangedEvent
import com.team4.live_calendar.global.websocket.SyncType
import org.springframework.context.ApplicationEventPublisher
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId

@Service
@Transactional(readOnly = true)
class RoomService(
    private val userRepository: UserRepository,
    private val calendarRepository: CalendarRepository,
    private val schedulingRoomRepository: SchedulingRoomRepository,
    private val roomMemberRepository: RoomMemberRepository,
    private val roomAccess: RoomAccess,
    private val roomMembership: RoomMembership,
    private val publicIds: PublicIds,
    private val eventPublisher: ApplicationEventPublisher,
    private val roomSignals: RoomSignals,
    private val roomLocks: RoomLocks,
) {

    // 방과 공통 캘린더를 만들고 방장을 첫 참여자로 넣는다
    @Transactional
    fun create(userId: Long, request: RoomCreateRequest): RoomDetailResponse {
        val owner = userRepository.findByIdOrNull(userId)
            ?: throw BusinessException(ErrorCode.USER_NOT_FOUND)
        val group = roomMembership.myGroup(userId, request.groupId)
        val timezone = validTimezone(request.timezone)
        validatePeriod(request)

        // 확정 일정을 담는 캘린더. 이름은 방 이름을 그대로 쓴다
        val calendar = calendarRepository.save(Calendar.create(request.name, null, null, timezone))
        val room = schedulingRoomRepository.save(
            SchedulingRoom.create(
                owner = owner,
                calendar = calendar,
                name = request.name,
                startDate = request.startDate,
                endDate = request.endDate,
                dailyStartTime = request.dailyStartTime,
                dailyEndTime = request.dailyEndTime,
                timezone = timezone,
            ),
        )
        roomMembership.join(room, owner, group)
        return toDetail(room, userId)
    }

    fun findMine(userId: Long): List<RoomSummaryResponse> =
        schedulingRoomRepository.findActiveRoomsOf(userId).map { RoomSummaryResponse.from(it, userId, publicIds) }

    // roomId는 방 코드(Sqids)
    fun get(userId: Long, roomId: String): RoomDetailResponse {
        val member = roomAccess.currentMember(roomId, userId)
        return toDetail(member.room, userId)
    }

    // roomId는 방 코드(Sqids)
    @Transactional
    fun leave(userId: Long, roomId: String) {
        val member = roomAccess.currentMember(roomId, userId)
        if (member.room.isOwner(userId)) throw BusinessException(ErrorCode.ROOM_OWNER_CANNOT_LEAVE)
        roomMembership.leave(member)
        // 내 다른 기기의 사이드바에서도 공통 캘린더가 빠지도록
        eventPublisher.publishEvent(DisplayChangedEvent(userId))
    }

    // 소프트 삭제. 참여 행·채팅·확정 일정 행은 그대로 두고, 모두의 달력에서만 뺀다
    @Transactional
    fun delete(userId: Long, roomId: String) {
        deleteRoom(roomAccess.ownedRoom(roomId, userId))
    }

    // 회원 탈퇴: 방장인 방은 삭제, 참여 중인 방은 나간다 (삭제·나가기와 같은 처리와 신호)
    @Transactional
    fun cleanUpForWithdrawal(userId: Long) {
        schedulingRoomRepository.findActiveRoomsOf(userId).forEach { room ->
            if (room.isOwner(userId)) {
                deleteRoom(room)
            } else {
                roomMemberRepository.findCurrentMember(requireNotNull(room.id), userId)?.let(roomMembership::leave)
            }
        }
    }

    private fun deleteRoom(room: SchedulingRoom) {
        // 참여 수락과 같은 방 줄을 잠가 차례로 처리한다. 수락이 먼저 커밋됐으면 아래 이용 관계 정리가 그 사람까지 지운다
        roomLocks.lock(requireNotNull(room.id))
        room.delete(Instant.now())
        roomMembership.hideRoomCalendarForAll(room)
        // 참여자 화면이 공통 캘린더 구독을 끊고 목록·일정을 다시 부른다 (이용 관계를 지워도 브로커 구독은 남아 받는다)
        eventPublisher.publishEvent(CalendarChangedEvent(SyncType.CALENDAR_DELETED, requireNotNull(room.calendar.id)))
        // 방 화면·채팅을 열어 둔 참여자에게 (사이드바·달력은 위 캘린더 신호가 맡는다)
        roomSignals.publish(room, RoomSignalType.ROOM_DELETED)
    }

    private fun toDetail(room: SchedulingRoom, userId: Long): RoomDetailResponse =
        RoomDetailResponse.from(
            room, roomMemberRepository.findActiveMembersWithUser(requireNotNull(room.id)), userId, publicIds,
        )

    // 끝 날짜는 마지막 날 포함, 비우면 끝 없음. 기간 길이 제한은 없다 (조회 API가 from·to로 나눠 본다)
    // 시간 범위는 자정을 넘어도 되므로(22:00~02:00) 시작·끝 시각은 검사하지 않는다
    private fun validatePeriod(request: RoomCreateRequest) {
        val endDate = request.endDate ?: return
        if (endDate.isBefore(request.startDate)) {
            throw BusinessException(ErrorCode.INVALID_ROOM_PERIOD)
        }
    }

    private fun validTimezone(timezone: String): String =
        try {
            ZoneId.of(timezone).id
        } catch (e: DateTimeException) {
            throw BusinessException(ErrorCode.INVALID_INPUT, "올바르지 않은 시간대입니다: $timezone")
        }

}
