package com.team4.live_calendar.domain.event.dto

import com.team4.live_calendar.domain.event.entity.Event
import com.team4.live_calendar.domain.event.entity.EventException
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Duration
import java.time.Instant

// 휴지통 목록의 한 줄 (일정 전체 또는 "이 일정만" 삭제한 회차). deletedBy는 지운 회원이 없어졌으면 null
data class TrashedEventResponse(
    val kind: Kind,
    @PublicId(PublicIdKind.EVENT) val id: Long,
    // 회차면 원래 회차 시작 (복원·영구 삭제의 occurrenceStart로 그대로 보낸다), 일정이면 null
    val occurrenceStart: Instant?,
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
    val title: String,
    val startAt: Instant,
    val endAt: Instant,
    val isAllDay: Boolean,
    val timezone: String,
    val rrule: String?,
    val deletedAt: Instant,
    val expiresAt: Instant,
    val deletedBy: DeletedBy?,
) {
    enum class Kind { EVENT, OCCURRENCE }

    data class DeletedBy(val nickname: String)

    companion object {
        fun from(event: Event, retention: Duration, deletedBy: DeletedBy?): TrashedEventResponse {
            val deletedAt = requireNotNull(event.deletedAt)
            return TrashedEventResponse(
                kind = Kind.EVENT,
                id = requireNotNull(event.id),
                occurrenceStart = null,
                calendarId = requireNotNull(event.calendar.id),
                title = event.title,
                startAt = event.startAt,
                endAt = event.endAt,
                isAllDay = event.isAllDay,
                timezone = event.timezone,
                rrule = event.rrule,
                deletedAt = deletedAt,
                expiresAt = deletedAt.plus(retention),
                deletedBy = deletedBy,
            )
        }

        // 회차: 바꿔 둔 내용이 있으면 그 값, 없으면 시리즈 제목과 원래 회차 시각
        fun from(exception: EventException, retention: Duration, deletedBy: DeletedBy?): TrashedEventResponse {
            val event = exception.event
            val deletedAt = requireNotNull(exception.deletedAt)
            val startAt = exception.startAt ?: exception.recurrenceId
            val endAt = exception.endAt ?: exception.recurrenceId.plus(Duration.between(event.startAt, event.endAt))
            return TrashedEventResponse(
                kind = Kind.OCCURRENCE,
                id = requireNotNull(event.id),
                occurrenceStart = exception.recurrenceId,
                calendarId = requireNotNull(event.calendar.id),
                title = exception.title ?: event.title,
                startAt = startAt,
                endAt = endAt,
                isAllDay = event.isAllDay,
                timezone = event.timezone,
                rrule = event.rrule,
                deletedAt = deletedAt,
                expiresAt = deletedAt.plus(retention),
                deletedBy = deletedBy,
            )
        }
    }
}
