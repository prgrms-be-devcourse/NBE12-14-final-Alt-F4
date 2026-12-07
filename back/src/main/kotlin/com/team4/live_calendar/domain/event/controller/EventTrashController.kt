package com.team4.live_calendar.domain.event.controller

import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.TrashedEventResponse
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import java.time.OffsetDateTime
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 캘린더별 일정 휴지통. 일정 편집 권한이 없으면 휴지통이 있는지도 알리지 않고 404
@RestController
@RequestMapping("/api/v1")
class EventTrashController(
    private val eventService: EventService,
) {

    // 30일이 지나지 않은 휴지통 일정, 최근 삭제순
    @GetMapping("/calendars/{calendarId}/trash")
    fun findTrash(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.CALENDAR) calendarId: Long,
    ): List<TrashedEventResponse> = eventService.findTrash(userId, calendarId)

    // occurrenceStart가 있으면 그 회차만 (휴지통 목록의 occurrenceStart를 그대로 보낸다)
    @PostMapping("/events/{id}/restore")
    fun restore(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) id: Long,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) occurrenceStart: OffsetDateTime?,
    ): EventResponse = eventService.restore(userId, id, occurrenceStart)

    // 휴지통에 있는 일정만 영구 삭제한다 (휴지통에 없으면 404)
    @DeleteMapping("/events/{id}/permanent")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun deletePermanently(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) id: Long,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) occurrenceStart: OffsetDateTime?,
    ) = eventService.deletePermanently(userId, id, occurrenceStart)
}
