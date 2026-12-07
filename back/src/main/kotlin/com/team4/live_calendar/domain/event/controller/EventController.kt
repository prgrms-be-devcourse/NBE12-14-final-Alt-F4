package com.team4.live_calendar.domain.event.controller

import com.team4.live_calendar.domain.event.dto.EventCreateRequest
import com.team4.live_calendar.domain.event.dto.EventResponse
import com.team4.live_calendar.domain.event.dto.EventUpdateRequest
import com.team4.live_calendar.domain.event.dto.RecurrenceScope
import com.team4.live_calendar.domain.event.service.EventService
import com.team4.live_calendar.global.exception.BusinessException
import com.team4.live_calendar.global.exception.ErrorCode
import com.team4.live_calendar.global.idempotency.IdempotencyService
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import com.team4.live_calendar.global.security.CurrentUserId
import jakarta.validation.Valid
import java.time.OffsetDateTime
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

// 노션 API 명세서는 /schedules 이지만, 엔티티·테이블 이름(Event)에 맞춰 /events 로 통일
@RestController
@RequestMapping("/api/v1/events")
class EventController(
    private val eventService: EventService,
    private val idempotencyService: IdempotencyService,
) {

    // Idempotency-Key 필수: 응답이 유실돼 다시 보내도 일정은 하나만 생기고 첫 응답을 받는다
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @CurrentUserId userId: Long,
        @RequestHeader(IdempotencyService.HEADER, required = false) idempotencyKey: String?,
        @Valid @RequestBody request: EventCreateRequest,
    ): EventResponse =
        idempotencyService.execute(userId, idempotencyKey, "POST /events", request, EventResponse::class.java) {
            eventService.create(userId, request)
        }

    // 기간 [from, to)와 겹치는 일정. 시간에 +가 들어가면 %2B로 인코딩하거나 UTC(Z)로 보낸다
    // timezone: 보는 사람 시간대 (예: Asia/Seoul). 종일 일정을 이 시간대의 날짜로 비교하며, 없으면 UTC
    @GetMapping
    fun findInRange(
        @CurrentUserId userId: Long,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) from: OffsetDateTime,
        @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) to: OffsetDateTime,
        @RequestParam(required = false) @PublicId(PublicIdKind.CALENDAR) calendarIds: List<Long>?,
        @RequestParam(required = false) timezone: String?,
    ): List<EventResponse> = eventService.findInRange(userId, from, to, calendarIds, timezone)

    // 내가 숨긴 일정 목록 (반복 일정은 시리즈 값 그대로)
    @GetMapping("/hidden")
    fun findHidden(
        @CurrentUserId userId: Long,
    ): List<EventResponse> = eventService.findHidden(userId)

    // 내 화면에서만 숨기기 (반복 일정은 시리즈 전체). 이미 숨겼어도 204
    @PutMapping("/{id}/hidden")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun hide(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) id: Long,
    ) = eventService.hide(userId, id)

    // 숨긴 일정 다시 보이기. 숨긴 적 없어도 204
    @DeleteMapping("/{id}/hidden")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun show(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) id: Long,
    ) = eventService.show(userId, id)

    @GetMapping("/{id}")
    fun get(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) id: Long,
    ): EventResponse = eventService.get(userId, id)

    // 반복 일정은 scope 필수 (THIS: 이 일정만, THIS_AND_FOLLOWING: 이 일정과 이후, ALL: 모든 반복 일정)
    // THIS·THIS_AND_FOLLOWING은 occurrenceStart에 기간 조회 응답의 occurrenceStart(원래 회차 시작)를 그대로 보낸다
    // 본문의 version이 지금 일정과 다르면 409 EVENT_VERSION_CONFLICT (다른 곳에서 먼저 수정함)
    // Idempotency-Key 필수: 수정은 됐는데 응답이 유실돼 같은 version으로 다시 보내도 409가 아니라 첫 응답을 받는다
    // 같은 본문이라도 범위·회차가 다르면 다른 요청이라 scope에 넣는다 (시각은 Instant로 바꿔 시차 표기와 상관없이 같게)
    @PatchMapping("/{id}")
    fun update(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) id: Long,
        @RequestParam(required = false) scope: RecurrenceScope?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) occurrenceStart: OffsetDateTime?,
        @RequestHeader(IdempotencyService.HEADER, required = false) idempotencyKey: String?,
        @Valid @RequestBody request: EventUpdateRequest,
    ): EventResponse =
        idempotencyService.execute(
            userId, idempotencyKey,
            "PATCH /events/$id?scope=$scope&occurrenceStart=${occurrenceStart?.toInstant()}",
            request, EventResponse::class.java,
        ) {
            eventService.update(userId, id, request, scope, occurrenceStart)
        }

    // version 필수: 상세 창을 열 때 받은 일정의 version. 다르면 409 EVENT_VERSION_CONFLICT (수정과 같은 규칙)
    // 없으면 400 INVALID_INPUT (스프링 기본 400은 code가 없어서 직접 검사한다)
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @CurrentUserId userId: Long,
        @PathVariable @PublicId(PublicIdKind.EVENT) id: Long,
        @RequestParam(required = false) version: Long?,
        @RequestParam(required = false) scope: RecurrenceScope?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) occurrenceStart: OffsetDateTime?,
    ) {
        val requiredVersion = version ?: throw BusinessException(ErrorCode.INVALID_INPUT, "삭제하려면 version이 필요합니다.")
        eventService.delete(userId, id, requiredVersion, scope, occurrenceStart)
    }
}
