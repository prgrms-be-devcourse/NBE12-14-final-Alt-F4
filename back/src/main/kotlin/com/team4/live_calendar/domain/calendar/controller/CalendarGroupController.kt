package com.team4.live_calendar.domain.calendar.controller

import com.team4.live_calendar.domain.calendar.dto.CalendarGroupRequest
import com.team4.live_calendar.domain.calendar.dto.CalendarGroupResponse
import com.team4.live_calendar.domain.calendar.dto.CalendarGroupWithCalendarsResponse
import com.team4.live_calendar.domain.calendar.service.CalendarGroupService
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 노션 API 명세서의 그룹 수정은 PATCH /groups 이지만, 어떤 그룹인지 알아야 해서 /groups/{id} 로 받는다
@RestController
@RequestMapping("/api/v1/groups")
class CalendarGroupController(
    private val calendarGroupService: CalendarGroupService,
    private val idempotencyService: IdempotencyService,
) {

    // 내 그룹과 그 안의 내 캘린더. 처음엔 그룹이 없어 빈 목록이다
    @GetMapping
    fun findMyGroups(@CurrentUserId userId: Long): List<CalendarGroupWithCalendarsResponse> =
        calendarGroupService.findMyGroups(userId)

    // Idempotency-Key 필수: 응답이 유실돼 다시 보내도 그룹은 하나만 생기고 첫 응답을 받는다
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @CurrentUserId userId: Long,
        @RequestHeader(IdempotencyService.HEADER, required = false) idempotencyKey: String?,
        @Valid @RequestBody request: CalendarGroupRequest,
    ): CalendarGroupResponse =
        idempotencyService.execute(userId, idempotencyKey, "POST /groups", request, CalendarGroupResponse::class.java) {
            calendarGroupService.create(userId, request)
        }

    // 이름만 바꾼다
    @PatchMapping("/{id}")
    fun rename(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.GROUP) id: Long,
        @Valid @RequestBody request: CalendarGroupRequest,
    ): CalendarGroupResponse = calendarGroupService.rename(userId, id, request)

    // 캘린더가 들어 있는 그룹은 409 GROUP_NOT_EMPTY
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.GROUP) id: Long,
    ) = calendarGroupService.delete(userId, id)
}
