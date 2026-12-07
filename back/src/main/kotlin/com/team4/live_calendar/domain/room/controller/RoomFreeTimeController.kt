package com.team4.live_calendar.domain.room.controller

import com.team4.live_calendar.domain.room.dto.FreeTimeResponse
import com.team4.live_calendar.domain.room.service.RoomFreeTimeService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import java.time.OffsetDateTime
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.web.bind.annotation.*

@RestController
@RequestMapping("/api/v1/rooms/{roomId}/free-times")
class RoomFreeTimeController(
    private val roomFreeTimeService: RoomFreeTimeService,
) {

    // 빈 구간이 실제 참석 가능을 보장하지는 않는다 (공유하지 않은 일정은 모른다)
    // 기간 [from, to) 안만 계산한다 (최대 93일). 시간에 +가 들어가면 %2B로 인코딩하거나 UTC(Z)로 보낸다
    @GetMapping
    fun find(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.ROOM) roomId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) from: OffsetDateTime,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) to: OffsetDateTime,
    ): FreeTimeResponse = roomFreeTimeService.find(userId, roomId, from, to)
}
