package com.team4.live_calendar.domain.calendar.controller

import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationAcceptRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationCreateRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationCreateResponse
import com.team4.live_calendar.domain.calendar.dto.CalendarMemberInvitationResponse
import com.team4.live_calendar.domain.calendar.service.CalendarMemberInvitationService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1")
class CalendarMemberInvitationController(
    private val calendarMemberInvitationService: CalendarMemberInvitationService,
) {

    @PostMapping("/calendars/{calendarId}/invitations")
    @ResponseStatus(HttpStatus.CREATED)
    fun invite(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.CALENDAR) calendarId: Long,
        @Valid @RequestBody request: CalendarMemberInvitationCreateRequest,
    ): CalendarMemberInvitationCreateResponse {
        val invitationId = calendarMemberInvitationService.invite(userId, calendarId, request)
        return CalendarMemberInvitationCreateResponse(id = invitationId)
    }

    @GetMapping("/calendar-invitations")
    fun findPendingReceived(
        @CurrentUserId userId: Long,
    ): List<CalendarMemberInvitationResponse> =
        calendarMemberInvitationService.findPendingReceived(userId)

    @PostMapping("/calendar-invitations/{invitationId}/accept")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun accept(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.CALENDAR_INVITATION) invitationId: Long,
        @Valid @RequestBody request: CalendarMemberInvitationAcceptRequest,
    ) = calendarMemberInvitationService.accept(userId, invitationId, request)

    @PostMapping("/calendar-invitations/{invitationId}/decline")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun decline(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.CALENDAR_INVITATION) invitationId: Long,
    ) = calendarMemberInvitationService.decline(userId, invitationId)
}
