package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.room.dto.RoomEventRequest
import com.team4.live_calendar.domain.room.dto.RoomEventUpdateRequest
import com.team4.live_calendar.domain.room.service.RoomEventService
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import java.time.OffsetDateTime
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/rooms/{roomId}/events")
class RoomEventController(
    private val roomEventService: RoomEventService,
    private val idempotencyService: IdempotencyService,
) {

    // 확정·수정·취소는 Idempotency-Key 필수: 응답이 유실돼 다시 보내도 한 번만 실행된다 (일정·알림·방 신호 모두 한 번)
    // 다시 보낸 요청은 첫 응답을 그대로 받는다. 수정은 내 재전송이 409(version)로 보이지 않고, 남의 수정은 여전히 409다
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun confirm(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
        @RequestHeader(IdempotencyService.HEADER, required = false) idempotencyKey: String?,
        @Valid @RequestBody request: RoomEventRequest,
    ): EventResponse =
        idempotencyService.execute(userId, idempotencyKey, "POST /rooms/$roomId/events", request, EventResponse::class.java) {
            roomEventService.confirm(userId, roomId, request)
        }

    // 기간 [from, to) 안만 (최대 93일). 시간에 +가 들어가면 %2B로 인코딩하거나 UTC(Z)로 보낸다
    @GetMapping
    fun findInRange(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) from: OffsetDateTime,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) to: OffsetDateTime,
    ): List<EventResponse> = roomEventService.findInRange(userId, roomId, from, to)

    @PatchMapping("/{eventId}")
    fun update(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) eventId: Long,
        @RequestHeader(IdempotencyService.HEADER, required = false) idempotencyKey: String?,
        @Valid @RequestBody request: RoomEventUpdateRequest,
    ): EventResponse =
        idempotencyService.execute(
            userId, idempotencyKey, "PATCH /rooms/$roomId/events/$eventId", request, EventResponse::class.java,
        ) {
            roomEventService.update(userId, roomId, eventId, request)
        }

    @DeleteMapping("/{eventId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun cancel(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) eventId: Long,
        @RequestHeader(IdempotencyService.HEADER, required = false) idempotencyKey: String?,
    ) {
        idempotencyService.execute(userId, idempotencyKey, "DELETE /rooms/$roomId/events/$eventId", null, Unit::class.java) {
            roomEventService.cancel(userId, roomId, eventId)
        }
    }

}
