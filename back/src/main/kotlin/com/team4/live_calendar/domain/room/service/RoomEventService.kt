package com.team4.live_calendar.domain.room.service

import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.repository.EventRepository
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.dto.RoomEventUpdateRequest
import com.team4.live_calendar.domain.room.entity.SchedulingRoom
import com.team4.live_calendar.domain.room.realtime.RoomSignalType
import com.team4.live_calendar.domain.room.realtime.RoomSignals
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.OffsetDateTime
import java.time.ZoneId

// 확정 일정은 방의 공통 캘린더에 들어가는 보통 일정이다
// 참여자는 공통 캘린더의 VIEWER라서, EventService의 ...WithAuthorization에 캘린더 역할 대신 방 권한(참여자·조율 범위) 검사를 넘긴다
@Service
@Transactional(readOnly = true)
class RoomEventService(
    private val roomAccess: RoomAccess,
    private val eventService: EventService,
    private val eventRepository: EventRepository,
    private val roomSignals: RoomSignals,
) {

    // 공유 일정과 겹쳐도 확정할 수 있다 (대화로 합의했는지는 시스템이 판단하지 않는다)
    // 공통 캘린더 id가 필요해서 참여자 확인을 먼저 한다 (생성은 잠금 조회가 없어 순서 제약이 없다)
    @Transactional
    fun confirm(userId: Long, roomId: String, request: RoomEventRequest): EventResponse {
        val room = roomAccess.currentMember(roomId, userId).room
        val response = eventService.createWithAuthorization(
            userId,
            EventCreateRequest(
                calendarId = requireNotNull(room.calendar.id),
                categoryId = null,
                title = request.title,
                description = null,
                location = null,
                startAt = request.startAt,
                endAt = request.endAt,
                timezone = room.timezone,
            ),
            authorize = { checkInRange(room, request.startAt, request.endAt) },
        )
        roomSignals.publish(room, RoomSignalType.ROOM_EVENTS_CHANGED)
        return response
    }

    // 화면이 보는 구간 [from, to)와 겹치는 확정 일정 (공유 일정 조회와 같은 규칙, 최대 93일)
    // 끝 없는 방은 확정 일정이 계속 쌓이므로 전부 돌려주지 않는다. 지난 일정도 그 구간을 보면 나온다
    fun findInRange(userId: Long, roomId: String, from: OffsetDateTime, to: OffsetDateTime): List<EventResponse> {
        val room = roomAccess.currentMember(roomId, userId).room
        val (fromAt, toAt) = from.toInstant() to to.toInstant()
        if (!fromAt.isBefore(toAt) || Duration.between(fromAt, toAt) > MAX_QUERY_RANGE) {
            throw BusinessException(ErrorCode.INVALID_DATE_RANGE)
        }
        // 확정 일정은 종일·반복이 없어서 순간끼리 바로 비교한다
        return eventRepository.findSingleOverlapping(listOf(requireNotNull(room.calendar.id)), fromAt, toAt)
            .map(EventResponse::from)
    }

    // 수정도 조율 범위 안에서만. 확정 일정은 제목·시간만 쓴다 (설명·장소·카테고리는 늘 비어 있다)
    @Transactional
    fun update(userId: Long, roomId: String, eventId: Long, request: RoomEventUpdateRequest): EventResponse {
        // 방은 잠금 조회 다음(authorize 안)에서야 찾을 수 있어서 밖으로 꺼내 신호에 쓴다
        lateinit var room: SchedulingRoom
        val response = eventService.updateWithAuthorization(
            userId,
            eventId,
            EventUpdateRequest(
                categoryId = null,
                title = request.title,
                description = null,
                location = null,
                startAt = request.startAt,
                endAt = request.endAt,
                version = request.version,
            ),
            // 일정을 잠근 다음에 실행된다
            authorize = { event ->
                room = roomOf(userId, roomId, event)
                checkInRange(room, request.startAt, request.endAt)
            },
        )
        roomSignals.publish(room, RoomSignalType.ROOM_EVENTS_CHANGED)
        return response
    }

    // 취소 = 일반 일정 삭제와 같다 (휴지통 이동, 이력·신호는 EventService가 한다)
    @Transactional
    fun cancel(userId: Long, roomId: String, eventId: Long) {
        lateinit var room: SchedulingRoom
        eventService.deleteWithAuthorization(userId, eventId, authorize = { event -> room = roomOf(userId, roomId, event) })
        roomSignals.publish(room, RoomSignalType.ROOM_EVENTS_CHANGED)
    }

    // 현재 참여자이고, 이 일정이 이 방 공통 캘린더의 일정이어야 한다
    // 다른 캘린더의 일정 id를 넣어 방 API로 고치지 못하게 한다
    private fun roomOf(userId: Long, roomId: String, event: Event): SchedulingRoom {
        val room = roomAccess.currentMember(roomId, userId).room
        if (event.calendar.id != room.calendar.id) throw BusinessException(ErrorCode.ROOM_EVENT_NOT_FOUND)
        return room
    }

    // 조율 기간 안의 어느 날짜 범위(room.windowOn) 하나에 통째로 들어가야 한다 (방 시간대 기준)
    // 범위가 자정을 넘으면(22:00~02:00) 시작 날짜의 범위일 수도, 전날 범위일 수도 있어서 둘 다 본다
    private fun checkInRange(room: SchedulingRoom, startAt: OffsetDateTime, endAt: OffsetDateTime) {
        val start = startAt.toInstant()
        val end = endAt.toInstant()
        val startDate = start.atZone(ZoneId.of(room.timezone)).toLocalDate()
        // 끝 날짜가 없으면 시작 날짜 뒤는 모두 조율 기간이다
        val lastDate = room.endDate

        val inRange = start.isBefore(end) &&
                listOf(startDate.minusDays(1), startDate)
                    .filter { !it.isBefore(room.startDate) && (lastDate == null || !it.isAfter(lastDate)) }
                    .any { date ->
                        val (windowStart, windowEnd) = room.windowOn(date)
                        !start.isBefore(windowStart) && !end.isAfter(windowEnd)
                    }
        if (!inRange) throw BusinessException(ErrorCode.OUT_OF_ROOM_RANGE)
    }

    companion object {
        // 공유 일정 조회(RoomSharedEventService)와 같은 값: 한 화면에 보이는 최대 기간
        private val MAX_QUERY_RANGE: Duration = Duration.ofDays(93)
    }
}
