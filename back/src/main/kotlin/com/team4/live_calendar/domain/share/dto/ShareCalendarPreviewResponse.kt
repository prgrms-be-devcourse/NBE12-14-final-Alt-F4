package com.team4.live_calendar.domain.share.dto

import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind
import java.time.Instant

data class ShareCalendarPreviewResponse(
    @PublicId(PublicIdKind.CALENDAR) val calendarId: Long,
    val categories: List<PreviewCategory>,
    val events: List<PreviewEvent>,
) {
    data class PreviewCategory(
        @PublicId(PublicIdKind.CATEGORY) val id: Long,
        val name: String,
        val color: String?,
    )

    data class PreviewEvent(
        @PublicId(PublicIdKind.EVENT) val id: Long,
        @PublicId(PublicIdKind.CATEGORY) val categoryId: Long?,
        val title: String,
        val startAt: Instant,
        val endAt: Instant,
        val isAllDay: Boolean,
        val occurrenceStart: Instant,
    )
}