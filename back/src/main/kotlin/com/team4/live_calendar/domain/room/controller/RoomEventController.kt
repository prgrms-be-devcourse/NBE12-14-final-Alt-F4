package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.dto.RoomEventUpdateRequest
import com.team4.live_calendar.domain.room.service.RoomEventService
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*
import java.time.OffsetDateTime

@RestController
@RequestMapping("/api/v1/rooms/{roomId}/events")
class RoomEventController(
    private val roomEventService: RoomEventService,
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun confirm(
        @CurrentUserId userId: Long,
        @PathVariable roomId: String,
        @Valid @RequestBody request: RoomEventRequest,
    ): EventResponse = roomEventService.confirm(userId, roomId, request)

    // 기간 [from, to) 안만 (최대 93일). 시간에 +가 들어가면 %2B로 인코딩하거나 UTC(Z)로 보낸다
    @GetMapping
    fun findInRange(
        @CurrentUserId userId: Long,
        @PathVariable roomId: String,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) from: OffsetDateTime,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) to: OffsetDateTime,
    ): List<EventResponse> = roomEventService.findInRange(userId, roomId, from, to)

    @PatchMapping("/{eventId}")
    fun update(
        @CurrentUserId userId: Long,
        @PathVariable roomId: String,
        @PathVariable eventId: Long,
        @Valid @RequestBody request: RoomEventUpdateRequest,
    ): EventResponse = roomEventService.update(userId, roomId, eventId, request)

    @DeleteMapping("/{eventId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancel(
        @CurrentUserId userId: Long,
        @PathVariable roomId: String,
        @PathVariable eventId: Long,
    ) = roomEventService.cancel(userId, roomId, eventId)

}
