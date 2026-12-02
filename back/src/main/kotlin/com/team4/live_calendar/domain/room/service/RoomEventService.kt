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
    // 방 삭제와 겹치지 않게 방을 먼저 잠그고 참여자를 확인한다
    @Transactional
    fun confirm(userId: Long, roomId: String, request: RoomEventRequest): EventResponse {
        val room = roomAccess.currentMemberForUpdate(roomId, userId).room
        val response = eventService.createWithAuthorization(
            userId,
            EventCreateRequest(
                calendarId = room.calendarId(),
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
        return eventRepository.findSingleOverlapping(listOf(room.calendarId()), fromAt, toAt)
            .map(EventResponse::from)
    }

    // 수정도 조율 범위 안에서만. 확정 일정은 제목·시간만 쓴다 (설명·장소·카테고리는 늘 비어 있다)
    @Transactional
    fun update(userId: Long, roomId: String, eventId: Long, request: RoomEventUpdateRequest): EventResponse {
        val room = roomAccess.currentMemberForUpdate(roomId, userId).room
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
            authorize = { event ->
                checkBelongsToRoom(room, event)
                checkInRange(room, request.startAt, request.endAt)
            },
        )
        roomSignals.publish(room, RoomSignalType.ROOM_EVENTS_CHANGED)
        return response
    }

    // 조율방 확정 일정 취소는 영구 삭제한다. 이력·알림·연결 데이터 정리는 EventService가 담당한다.
    @Transactional
    fun cancel(userId: Long, roomId: String, eventId: Long) {
        val room = roomAccess.currentMemberForUpdate(roomId, userId).room
        eventService.deletePermanentlyWithAuthorization(userId, eventId, authorize = { event -> checkBelongsToRoom(room, event) })
        roomSignals.publish(room, RoomSignalType.ROOM_EVENTS_CHANGED)
    }

    // 현재 참여자이고, 이 일정이 이 방 공통 캘린더의 일정이어야 한다
    // 다른 캘린더의 일정 id를 넣어 방 API로 고치지 못하게 한다
    private fun checkBelongsToRoom(room: SchedulingRoom, event: Event) {
        if (event.calendar.id != room.calendarId()) throw BusinessException(ErrorCode.ROOM_EVENT_NOT_FOUND)
    }

    // 맞닿은 24시간 범위는 하나로 보고, 방의 실제 시작·끝과 시간 공백은 지킨다.
    private fun checkInRange(room: SchedulingRoom, startAt: OffsetDateTime, endAt: OffsetDateTime) {
        if (!room.containsInterval(startAt.toInstant(), endAt.toInstant())) {
            throw BusinessException(ErrorCode.OUT_OF_ROOM_RANGE)
        }
    }

    companion object {
        // 공유 일정 조회(RoomSharedEventService)와 같은 값: 한 화면에 보이는 최대 기간
        private val MAX_QUERY_RANGE: Duration = Duration.ofDays(93)
    }
}
