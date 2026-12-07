package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.domain.room.dto.RoomCreateRequest
import com.team4.live_calendar.domain.room.dto.RoomDetailResponse
import com.team4.live_calendar.domain.room.dto.RoomSummaryResponse
import com.team4.live_calendar.domain.room.service.RoomService
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/rooms")
class RoomController(
    private val roomService: RoomService,
    private val idempotencyService: IdempotencyService,
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    // Idempotency-Key 필수: 응답이 유실돼 다시 보내도 방은 하나만 생기고 첫 방의 응답을 받는다
    fun create(
        @CurrentUserId userId: Long,
        @RequestHeader(IdempotencyService.HEADER, required = false) idempotencyKey: String?,
        @Valid @RequestBody request: RoomCreateRequest,
    ): RoomDetailResponse =
        idempotencyService.execute(userId, idempotencyKey, "POST /rooms", request, RoomDetailResponse::class.java) {
            roomService.create(userId, request)
        }

    @GetMapping
    fun findMine(@CurrentUserId userId: Long): List<RoomSummaryResponse> =
        roomService.findMine(userId)

    // roomId는 방 코드(Sqids, Crockford Base32 6자 이상)
    @GetMapping("/{roomId}")
    fun get(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
    ): RoomDetailResponse = roomService.get(userId, roomId)

    // 경로의 me: 남을 내보내는 기능(강퇴)은 없다
    @DeleteMapping("/{roomId}/members/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun leave(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
    ) = roomService.leave(userId, roomId)

    // 방장만. 되돌리는 기능은 없다
    @DeleteMapping("/{roomId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
    ) = roomService.delete(userId, roomId)

}
