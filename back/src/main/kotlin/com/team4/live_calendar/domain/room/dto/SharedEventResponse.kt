package com.team4.live_calendar.domain.room.dto

import com.team4.live_calendar.domain.event.service.EventOccurrenceReader
import com.team4.live_calendar.domain.room.entity.RoomSharedEvent
import com.team4.live_calendar.domain.room.entity.SharedEventDisplayMode
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant

// 다른 참여자에게는 제목·설명·장소를 주지 않는다 (기능 정의서: 응답 데이터에서도 제외)
// 반복 일정은 조율 범위 안 회차마다 한 줄이고 id가 같다
data class SharedEventResponse(
    // 공유 ID. 표시 방식 변경·공유 빼기에 쓴다
    @PublicId(PublicIdKind.SHARED_EVENT) val id: Long,
    // 공유한 회원의 태그
    @PublicId(PublicIdKind.USER) val tag: Long,
    val nickname: String,
    val isMine: Boolean,
    val displayMode: SharedEventDisplayMode,
    // CALENDAR_NAME_AND_TIME으로 공유했을 때만
    val calendarName: String?,
    // 내가 공유한 일정만 (내 공유 목록을 관리할 때 무슨 일정인지 알아보도록)
    val title: String?,
    // 내가 공유한 일정만. 일정 고르는 화면에서 이미 공유한 일정에 체크를 미리 켜는 데 쓴다
    @PublicId(PublicIdKind.EVENT) val eventId: Long?,
    // 본인의 공유 목록을 원본 캘린더와 카테고리로 묶을 때만 제공한다
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long?,
    @PublicId(PublicIdKind.CATEGORY) val categoryId: Long?,
    val startAt: Instant,
    val endAt: Instant,
    val isAllDay: Boolean,
) {
    companion object {
        fun of(
            shared: RoomSharedEvent,
            occurrence: EventOccurrenceReader.Occurrence,
            isMine: Boolean,
        ): SharedEventResponse {
            val event = shared.event
            return SharedEventResponse(
                id = requireNotNull(shared.id),
                tag = requireNotNull(shared.member.user.id),
                nickname = shared.member.user.nickname,
                isMine = isMine,
                displayMode = shared.displayMode,
                calendarName = event.calendar.name.takeIf { shared.displayMode == SharedEventDisplayMode.CALENDAR_NAME_AND_TIME },
                title = event.title.takeIf { isMine },
                eventId = event.id.takeIf { isMine },
                calendarId = if (isMine) event.calendar.id else null,
                categoryId = if (isMine) event.category?.id else null,
                startAt = occurrence.startAt,
                endAt = occurrence.endAt,
                isAllDay = event.isAllDay,
            )
        }
    }
}
