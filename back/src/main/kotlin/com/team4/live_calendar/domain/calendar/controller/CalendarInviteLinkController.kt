package com.team4.live_calendar.domain.calendar.controller

import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkAcceptRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkAcceptResponse
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkPreviewResponse
import com.team4.live_calendar.domain.calendar.dto.CalendarInviteLinkResponse
import com.team4.live_calendar.domain.calendar.service.CalendarInviteLinkService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class CalendarInviteLinkController(
    private val calendarInviteLinkService: CalendarInviteLinkService,
) {

    @PostMapping("/calendars/{calendarId}/invite-links")
    @ResponseStatus(HttpStatus.CREATED)
    fun issue(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.CALENDAR) calendarId: Long,
        @Valid @RequestBody request: CalendarInviteLinkCreateRequest,
    ): CalendarInviteLinkResponse = calendarInviteLinkService.issue(userId, calendarId, request)

    @DeleteMapping("/calendars/{calendarId}/invite-links")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun revoke(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.CALENDAR) calendarId: Long,
    ) = calendarInviteLinkService.revoke(userId, calendarId)

    @GetMapping("/calendar-invite-links/{token}")
    fun preview(
        @CurrentUserId userId: Long,
        @PathVariable token: String,
    ): CalendarInviteLinkPreviewResponse = calendarInviteLinkService.preview(userId, token)

    @PostMapping("/calendar-invite-links/{token}/accept")
    fun accept(
        @CurrentUserId userId: Long,
        @PathVariable token: String,
        @Valid @RequestBody request: CalendarInviteLinkAcceptRequest,
    ): CalendarInviteLinkAcceptResponse = calendarInviteLinkService.accept(userId, token, request)
}
