package com.team4.live_calendar.domain.event.dto

import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.entity.EventException
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant

// 배포 전에 저장된 멱등성 응답에 작성자 ID가 있어도 재전송할 수 있게 한다.
@JsonIgnoreProperties("userId")
data class EventResponse(
    @PublicId(PublicIdKind.EVENT) val id: Long,
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
    @PublicId(PublicIdKind.CATEGORY) val categoryId: Long?,
    val title: String,
    val description: String?,
    val location: String?,
    val startAt: Instant,
    val endAt: Instant,
    val isAllDay: Boolean,
    val timezone: String,
    val rrule: String?,
    // 반복 일정의 회차: 이 회차의 원래 시작 (회차를 옮겨도 그대로) / 반복 없는 일정·상세·생성·전체 수정: startAt과 같음
    // 이 일정만 수정·삭제할 때 이 값을 그대로 보낸다
    val occurrenceStart: Instant,
    // 충돌 감지용. 반복 회차·바뀐 회차는 시리즈의 version. 수정할 때 그대로 보낸다
    val version: Long,
    val createdAt: Instant,
    val updatedAt: Instant,
) {
    companion object {
        // 반복 일정의 회차는 startAt, endAt에 그 회차의 시간을 넣는다 (id는 시리즈와 같음)
        fun from(
            event: Event,
            startAt: Instant = event.startAt,
            endAt: Instant = event.endAt,
            occurrenceStart: Instant = startAt,
        ): EventResponse =
            EventResponse(
                id = requireNotNull(event.id),
                calendarId = requireNotNull(event.calendar.id),
                categoryId = event.category?.id,
                title = event.title,
                description = event.description,
                location = event.location,
                startAt = startAt,
                endAt = endAt,
                isAllDay = event.isAllDay,
                timezone = event.timezone,
                rrule = event.rrule,
                occurrenceStart = occurrenceStart,
                version = event.version,
                createdAt = event.createdAt,
                updatedAt = event.updatedAt,
            )

        // 이 일정만 수정한 회차: 제목·설명·장소·시간·수정 시각은 예외 값, 나머지는 반복 일정 값
        fun from(event: Event, exception: EventException): EventResponse =
            from(event, requireNotNull(exception.startAt), requireNotNull(exception.endAt), exception.recurrenceId)
                .copy(
                    title = requireNotNull(exception.title),
                    description = exception.description,
                    location = exception.location,
                    updatedAt = exception.updatedAt,
                )
    }
}
