package com.team4.live_calendar.domain.share.dto

import com.team4.live_calendar.domain.share.entity.ShareCalendarConnection
import com.team4.live_calendar.domain.share.entity.ShareInfo
import com.team4.live_calendar.global.publicid.PublicId
import com.team4.live_calendar.global.publicid.PublicIdKind

data class MyShareResponse(
    @PublicId(PublicIdKind.SHARE) val shareId: Long,
    val title: String,
    val content: String?,
    val imageUrl: String?,
    val isPublic: Boolean,
    val calendars: List<SharedCalendar>,
    val tags: List<String>,
) {
    data class SharedCalendar(@PublicId(PublicIdKind.CALENDAR) val calendarId: Long, val name: String)

    companion object {
        fun from(
            share: ShareInfo,
            imageUrl: String?,
            connections: List<ShareCalendarConnection>,
            tags: List<String>,
        ): MyShareResponse =
            MyShareResponse(
                shareId = requireNotNull(share.id),
                title = share.title,
                content = share.content,
                imageUrl = imageUrl,
                isPublic = share.isPublic,
                calendars = connections.map { connection ->
                    SharedCalendar(
                        calendarId = requireNotNull(connection.calendar.id),
                        name = connection.calendar.name,
                    )
                },
                tags = tags,
            )
    }
}
