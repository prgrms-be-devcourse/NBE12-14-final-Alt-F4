package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.domain.room.dto.RoomMessageRequest
import com.team4.live_calendar.domain.room.dto.RoomMessageResponse
import com.team4.live_calendar.domain.room.service.RoomMessageService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.*

// 받기는 STOMP 방 주소(/topic/rooms/{방 코드})로 온다. 놓친 메시지는 이력으로 채운다
@RestController
@RequestMapping("/api/v1/rooms/{roomId}/messages")
class RoomMessageController(
    private val roomMessageService: RoomMessageService,
) {

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun send(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
        @Valid @RequestBody request: RoomMessageRequest,
    ): RoomMessageResponse = roomMessageService.send(userId, roomId, request)

    // 최신순 50개. 더 이전은 before에 받은 목록의 가장 오래된 메시지 id
    @GetMapping
    fun findRecent(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
        @RequestParam(required = false) @PublicId(PublicIdKind.ROOM_MESSAGE) before: Long?,
    ): List<RoomMessageResponse> = roomMessageService.findRecent(userId, roomId, before)

}
